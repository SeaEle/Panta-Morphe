# ローマ字補正の教師と段階的蒸留

Android 用の推論コードから独立した実験。合成打鍵で、前後の打鍵・配列・辞書から置換と抜けを推定する。大きいモデルの重み、PyTorch、訓練データは配布アプリや本家への提案に含めない。端末の入力や個人辞書は使わない。

[学習結果、採用判断と実機での処理時間](TEACHER_RESULTS.md) を別にまとめた。

## 評価設計

- [辞書から作った読み](README.md) を誤り生成前に訓練139,704、開発7,803、テスト7,719に分割。ハッシュが違うデータは拒否する。近接打鍵・数字・抜け・転置・複合的な誤りを生成し、紛らわしい実在語は正例としても学習する。
- [教師](train_teacher.py) は幅768の PQR2 を固定し、18層、幅1,536の双方向 Transformer で誤りのスコアを補う。526,711,116パラメータ。学習前の差分をゼロにし、同じ精度と入力で元モデルの予測に一致することを検査する。学習した行列は BF16、固定部分と1次元の係数は FP32 で保存する。
- [蒸留](distill_stages.py) は教師 → 幅768 → 幅384 → 幅160 → 幅96。各段階で既存の重みから始める。2つの出力を別々に温度1.7で平滑化し、正解に対する損失に教師との KL ダイバージェンスを混ぜる。最後の4分の1で教師の割合を半減させる。幅768は中間段階。端末では超軽量が96、標準が160、フルが160と384を使う。
- 各段階で同じ出発点・合成例・学習率の対照を用意する。対照は正解だけを学習する。保存の判断には共通の開発例6,000件だけを使う。生徒は正しい綴りの維持数が初期値より6件以上悪化した時点を除いて損失の最小値を選ぶ。重みを選んだ後に8ビット量子化し、固定した別の評価例で実際の候補検索を比較する。生徒を作っただけでは採用しない。

## 実行

Python 3.11 以上、PyTorch 2.9、NumPy、psutil、BF16 対応 CUDA GPU を想定。CPU で小型の検査もできる。

```sh
(cd qwerty-tools && python -m unittest test_generation test_teacher)
python qwerty-tools/prepare_eval.py local-build/eval
python qwerty-tools/train_teacher.py --words local-build/eval/words.tsv \
  --base "$CNN768" --base-sha "$CNN768_SHA" --batch 160 --steps 12000 \
  --work local-build/teacher --output local-build/stats/teacher
```

量子化前の信頼できるチェックポイントを別途用意する。製品用の量子化ファイルから元の浮動小数点の値は復元できない。[前世代の手順](GENERATION.md) で再学習した場合は自分で得たファイルの SHA-256 を指定する。ハードウェアやソフトウェアによって結果が変わり得る。

| 幅 | 実験の初期重みの SHA-256 |
|---|---|
| 768 | `3504dd1f9d68317ea331574439338edccf59badcf4197b92213f6d07859f6cbc` |
| 384 | `efcb2fb2007d37122d1e6028a9b39d5635f68b0e377d06ad28d83280f6c9eedc` |
| 160 | `3d97db61c02a4fc5a6ac513774e41d550662157f82d5782f45eb8fc44c60ed93` |
| 96 | `b4c07cf1e298af98138a668ff1a3ffc80671e7cc5e49dfe2edd92177451301d9` |

次の例は最初の蒸留と対照。以降は `--base` を各幅の初期重み、`--teacher` を直前の蒸留の `best.pt` に替え、実行ごとに別のディレクトリを使う。親のハッシュは保存後に照合する。

```sh
python qwerty-tools/distill_stages.py --words local-build/eval/words.tsv \
  --base "$CNN768" --base-sha "$CNN768_SHA" --teacher local-build/teacher/best.pt \
  --teacher-sha "$TEACHER_SHA" --work local-build/kd768 --output local-build/stats/kd768
python qwerty-tools/distill_stages.py --words local-build/eval/words.tsv \
  --base "$CNN768" --base-sha "$CNN768_SHA" --mix 0 \
  --work local-build/control768 --output local-build/stats/control768
```

中断した場合は作業ディレクトリの `last.pt` があることを確認し、同じ引数に `--resume` を加える。出力先の `events.jsonl` は設定と集計、`romaji-v2.bin` は生徒の量子化済み重み。重みの比較には [JVM](compare_generation.py) と [実機](devicebench/README.md) の同じ合成例を使用する。

## 端末用の重みだけを交換して比較する

以下のスクリプトはフォーク用。ビルド済みの拡張 JAR と別の、新しいファイルに出力する。Kotlin パッチ、Java の検索ロジック、辞書、順位付け、しきい値、端末設定には触れない。各スロットで PQR2 の型・幅・深さ・サイズを確認し、更新したクラス以外が同一であることを検査する。ビルドには JDK 21 と Python 3.11 以上を使う。

```bash
(cd qwerty-tools && python3 -m unittest test_candidate_jar test_paired_students)
base=local-build/stats
for name in kd control; do
  python3 qwerty-tools/candidate_jar.py "$base/$name.jar" \
    --ultra "$base/${name}96/romaji-v2.bin" \
    --standard "$base/${name}160/romaji-v2.bin" \
    --helper "$base/${name}384/romaji-v2.bin"
  python3 qwerty-tools/compare_generation.py local-build/eval "$base/${name}-report" \
    --jar "$base/$name.jar" --workers 2
done
python3 qwerty-tools/compare_generation.py local-build/eval "$base/current-report" --workers 2
python3 qwerty-tools/paired_students.py local-build/eval "$base/current-report" \
  "$base/control-report" "$base/kd-report" "$base/paired"
```

3回とも同じコミットのツールと同じ評価データを使う。`paired/comparison.csv` で `distilled-` は現行と蒸留、`control-` は現行と対照、`paired-` は対照と蒸留を同じ処理量で比較する。`gain2` と `loss2` は上位2候補に入った件数の増減を別に数える。`delta2_pp` は差をポイントで示し、`se2_pp` は元の読みが同じ誤りをまとめて計算した標準誤差。正しい入力を守る指標も別に記録する。同じ入力を何度も使って条件を選んだ場合、結果は探索的な比較として扱う。

## 辞書や候補順位付けを通さずに比較する

学習後に Teacher の残差を加える前と後を同じ FP32 条件で比較する。保存時に BF16 へ丸めたパラメーターの精度は戻らない。次のコマンドは検証用の元データ・教師のハッシュを確認し、個別の入力例を出力せずに集計する。スマホ用の8ビット重みは同じデコーダーで別に比較する。GPU がなければ --device cpu を指定できる。

```bash
python3 qwerty-tools/score_teacher.py local-build/eval/blind-v3.tsv \
  local-build/teacher/best.pt --sha256 "$TEACHER_SHA" --device cuda
python3 qwerty-tools/score_keys.py local-build/eval/blind-v3.tsv \
  "$base"/kd*/romaji-v2.bin "$base"/control*/romaji-v2.bin --device cuda
```

入力キー列をそのままの綴りに戻せたかを判定する。誤入力は9種類×1,800件の計16,200件。かなに直した時点で正解になる例も含むため、候補検索の16,111件とは分母が違う。正しい打鍵、入力途中の維持を各1,800件で別に評価し、長さ上限を超えうる複合語はこの試験から除く。

## 連続して抜けたキーを含む追加実験

通常の訓練例で、2文字が隣り合って抜ける場合を避ける処理があった。[追加例の生成](gap_examples.py) では、1か所の空きに2文字を出せないモデルのため、すぐ隣の文字を含めて3文字を並べ直す。例えば ABC のうち C だけが入力されたら、C の前、C の位置、次の文字の前に A, B, C の正解を置く。末尾なら直前のキーと終端を使う。端末の出力形式は変わらない。

幅768までを共通とし、384、160、96 の各蒸留と対照に `--gap-rate 0.10` を追加する。元の例の10%を、連続した2文字抜け35%、離れた2文字抜け30%、1文字抜けと隣のキーへの誤打35%の混合で置き換える。学習元は訓練用の7〜20キーの綴り。開発用の2,400例も別に記録するが、選択には元の6,000例の損失と保護条件だけを使う。0にすれば元の乱数列と設定を維持する。

評価用は同じテスト分割から3,000の読みを選び直す。訓練で見ていない読みだが、他の評価と共通の読みがある。各読みにつき語頭・語中・語尾・離れた2文字抜け・1文字抜けと隣接打鍵・正しい打鍵・入力途中を別々に調べる。語尾の脱落は途中の入力と区別できない場合がある。末尾の補完は入力中の保護と分けて解釈する。

```bash
(cd qwerty-tools && python -m unittest test_gap_examples test_teacher test_generation test_paired_students)
# current.jar は現行版。control.jar と kd.jar は比較する追加学習の各版。
for name in current control kd; do
  python3 qwerty-tools/compare_generation.py local-build/eval "$base/gaps-$name" \
    --omissions --jar "$base/$name.jar" --workers 2
done
python3 qwerty-tools/paired_students.py local-build/eval "$base/gaps-current" \
  "$base/gaps-control" "$base/gaps-kd" "$base/gaps-paired" --omissions
```

## 教師に従う位置を限定して比較する

幅768までの共通の蒸留の後、384、160、96 の各蒸留で `--gap-rate 0.10 --agree-only` を使う。各キーで置換と挿入を別々に判定する。教師が、開発用評価と同じ補正を加えても正解ラベルを選ばない場合、その出力に対しては正解だけで学習する。教師が正解を選んだ側には従来の蒸留の損失を使う。どちらも無視対象のラベル、先頭、パディングは学習しない。終端の直前の挿入は判定に含む。正解だけで学習する対照は `--mix 0 --gap-rate 0.10` の実行と共通である。

## 生徒と対照の照合

`verify_distillation.py` で、各段階の親チェックポイントの SHA-256、初期重みと設定、開発時点の選択、書き出した PQR2 の形式とハッシュを記録に照らして検査する。4個のディレクトリは幅768、384、160、96の順で渡す。別のデータで再学習した重みを混ぜない。同じ入力を保証するには訓練ソースと読みの分割も同一にする。`--teacher-file` を省略した場合は記録上のハッシュだけを使う。教師のファイルを指定してもハッシュ計算にのみ使い、PyTorch で読み込まない。

```bash
(cd qwerty-tools && python3 -m unittest test_verify_distillation test_teacher)
python3 qwerty-tools/verify_distillation.py "$base/teacher" \
  --teacher-file local-build/teacher/best.pt \
  --students "$base/kd768" "$base/kd384" "$base/kd160" "$base/kd96" \
  --controls "$base/control768" "$base/control384" "$base/control160" "$base/control96" \
  > "$base/verified.json"
```
