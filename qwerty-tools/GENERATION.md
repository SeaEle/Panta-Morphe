# 日本語 QWERTY の軽量・大型モデル比較

Panta v1.12.0 を基点にしたフォークで、ローマ字の誤入力を修正するモデルを比較した。対象は候補生成部分。Zenz、かな漢字変換、グライド入力、12キーの重みは変更していない。通常ビルドではこれまでのモデルを使い続ける。試作は端末上の既存キーボードとは独立して検証できる。

## 試作したモデル

| 構成 | 主モデル | 必要に応じた追加推論 | 合計バイト |
|---|---|---|---:|
| 現行軽量 | PQR1 幅56 | なし | 40,012 |
| 新軽量 | PQR2 幅96 | なし | 250,484 |
| 現行標準 | PQR2 幅160 | なし | 662,004 |
| 現行フル | PQR2 幅160 | 幅384（3,650,612 B） | 4,312,616 |
| 次世代フル | PQR2 幅160 | 幅768（14,377,268 B） | 15,039,272 |

- すべて出力チャネル単位で重みを8ビットに量子化した。補助の候補順位モデルと検索索引は表の容量に含まない。新軽量では現行軽量で省いた読み索引と通常の候補探索も使う。新軽量の所要時間と正解率にはこの差も含まれる。
- 新軽量は幅384の学習済みモデルを教師とし、正解ラベルと教師の予測分布を併用する。教師の重み付けは最初26%で、最終4分の1の期間で下げる。学習は13,631,488例。
- 次世代フルは既存の幅384の隠れチャネルを2組に複製し、次の層の入力重みを2分割する。対になる重みに逆符号の微小な差を付けて、初期予測を維持しつつ更新後に異なる特徴を獲得できるようにした。学習開始前に出力の一致を検査した。追加学習は2,883,584例。
- 両モデルとも、正しい綴り・打ちかけ・似た正しい単語も学習し、前の軽量版の追加学習で悪化した隣接文字の入れ替えを明示的に混ぜた。学習には合成した誤入力を使い、個人の入力や学習履歴を使っていない。
- [学習処理](train_gpu.py) では、辞書を読みごとに先に分割し、139,704読みを訓練に使用した。開発用の固定6,000例で損失が最も低い時点を選び、評価用の語や候補正解率でチェックポイントを選択しない。GPU は RTX 3090。

## 測定方法

1. [候補の評価](compare_generation.py) では、辞書・キー位置・モデル・候補順位付けを含む Java の候補生成に固定の合成打鍵を渡した。13区分23,400件のうち、誤り9区分16,200件から読みが正解と一致した89件を除いた16,111件が主評価。
2. 別の評価では主評価の語と複合語の構成要素を除いた1,194読みを使った。隣接キー、文字抜け、転置、2文字抜けの合計4,776件から修正不要の14件を除いた。短語と長語が多いため主評価と合算しない。正しい語や方言、識別子の高確信の誤変更も検査した。
3. [単体の評価](score_keys.py) では、各モデルの量子化済みデータを読み込み、辞書と候補探索を外した。位置ごとに最も確率が高い文字と挿入を使い、元のローマ字列に完全一致するかを全16,200件で確認した。かなが同じでもローマ字が異なれば不正解。フル構成では追加モデル単体を測る。
4. [実機試験](devicebench/README.md) では、本体の候補生成と ARM64 ライブラリを、権限を要求しない一時アプリで実行した。各区分の末尾4件で準備し、先頭36件ずつ、計468件で計測した。機種ごとに順序を反転して2回測り、同じ入力を正解率の分母に2回含めない。各設定でプロセスを新しくした。検索処理は同期呼び出しで測定し、初期化、描画、実際の確定や送信は所要時間に含まない。

## 再現手順

[ビルドと試験](README.md) に従い JDK 21、Android SDK、NDK r30 と評価セットを準備する。学習には PyTorch、NumPy、psutil と CUDA が必要。以下の実行例では GPU 1枚で1本ずつ学習する。計算環境で結果は変動する。フォークには元の量子化前のチェックポイントや大型バイナリを含めていない。既存の教師がなければ、次の条件で教師を再学習し、生成した教師のハッシュを使う。

```bash
bash gradlew -p qwerty-tools --max-workers=3 testBundle jar
bash qwerty-tools/test-bundle.sh
python3 qwerty-tools/test_generation.py
python3 qwerty-tools/prepare_eval.py local-build/eval
tools=qwerty-tools
work=local-build/models
mkdir -p "$work"
python3 "$tools/train_gpu.py" --words local-build/eval/words.tsv --hard --width 384 \
  --epochs 120 --steps 256 --batch 1024 --workers 6 --lr .0016 --seed 721091 \
  --output "$work/teacher" --scratch "$work/train384"
teacher="$work/teacher/best.pt"
sha=$(sha256sum "$teacher" | cut -d' ' -f1)
common=(--words local-build/eval/words.tsv --teacher "$teacher" --teacher-hash "$sha" --hard --workers 5 --steps 256)
python3 "$tools/train_gpu.py" "${common[@]}" --width 96 --epochs 52 --batch 1024 \
  --seed 320096 --lr .003 --swaps .0625 --mix .26 --output "$work/small" --scratch "$work/train96"
python3 "$tools/train_gpu.py" "${common[@]}" --width 768 --epochs 22 --batch 512 \
  --seed 320768 --lr .00019 --swaps .065 --mix 0 --widen --output "$work/big" --scratch "$work/train768"
light="$work/small/romaji-v2.bin"
large="$work/big/romaji-v2.bin"
python3 "$tools/compare_generation.py" local-build/eval "$work/report" --lite "$light" --full "$large" --workers 2
python3 "$tools/score_keys.py" --device cuda local-build/eval/blind-v3.tsv "$light" "$large"
```

- 評価時の教師（量子化前）の SHA-256 は `efcb2fb2007d37122d1e6028a9b39d5635f68b0e377d06ad28d83280f6c9eedc`。評価用ファイルはハッシュを照合する。学習の再実行では空の出力先と作業先を使う。
- 実機比較には [devicebench](devicebench/README.md) の手順で、上記の `$light` と `$large` を渡す。実機で使う ARM64 ライブラリもこの版のソースから再ビルドする。テストアプリは測定後に削除する。
- 新軽量だけを別ビルドで試す場合は専用の作業ツリーで `python3 qwerty-tools/embed_model.py "$light"` を実行して主モデルを差し替え、処理量を「標準」にする。次世代フルだけを試す場合は別の未変更のツリーで `python3 qwerty-tools/embed_model.py "$large" --large` を実行し「詳しく調べる」を使う。両操作を同じツリーで行うと、フル構成の主モデルも変わるため比較条件が異なる。
