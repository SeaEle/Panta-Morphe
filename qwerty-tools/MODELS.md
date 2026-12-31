# 補正の速さとモデルの内訳

対象は Panta v1.12.0 を基点にしたこのフォーク。機能を提供するエンジン、学習済みの重み、検索用辞書を分ける。以下の B はバイト。ファイルは APK の ZIP エントリの展開後、生成クラスは埋め込みデータを復号した長さまたは予算管理用の BYTES 定数で計上する。辞書 ZIP の中身は再展開しない。APK の圧縮率、DEX、実行ライブラリ、使用メモリ、個人学習データはこの集計に含まない。複数の機能から使うものは一度だけ数える。

## 本家で利用できる機能

| 機能 | エンジン、モデル、辞書 | 容量 (B) |
|---|---|---:|
| ライブ変換、文節編集、補完、登録語の変換、シンプルでの辞書補完 | Mozkey、mozc.data（変換辞書・統計データ） | 45,634,668 |
| 文章全体の文脈を反映した再変換 | Zenz v3.2-small Q5_K_M、zenz.gguf | 73,871,936 |
| 日本語 QWERTY のグライド入力 | Sumire、sumire_glide_v1.sgm | 456,136 |
| 同上、かなの並びの評価 | Sumire、sumire_kana_v1.slm | 2,845,804 |
| 日本語と英語の自動判別 | Meltype、meltype_dict.zip（追加補正でも共用） | 1,513,351 |
| シンプルの基本変換、Gboard 候補、実験的なローマ字の自動修正 | Gboard のエンジン、言語ごとの追加データ | 端末依存 |
| 作文支援、音声入力、翻訳など | Gboard・PixelBoard・端末側のサービス | 個別容量は未算定 |
| 確定操作、長押し、12キーの形の調整、テーマ、クリップボード、チュートリアル、オフライン設定 | UI と制御処理 | 専用モデルなし |

5ファイル合計 **124,321,895 B**。mozc.data と Zenz を同梱した構成で計測。別途取得する構成では APK 本体にこの2ファイルが入らない。[本家の仕様](https://github.com/nanbeimerco/Panta-Morphe/tree/v1.12.0)と [DataAssets](../extensions/panta-extension/src/main/java/dev/mozkey/bridge/DataAssets.java) を参照。

## このフォークで追加・拡張した機能

| 用途 | 実装 | 容量 (B) |
|---|---|---:|
| 日本語 QWERTY の誤打鍵・挿入・抜け、軽量 | RomanLiteWeights、PQR1 | 40,012 |
| 同、標準 | RomanWeights、PQR2 | 662,004 |
| 同、詳しく調べるときの追加推論 | RomanLargeWeights、PQR2 | 3,650,612 |
| 読みの照合 | ReadingData | 972,771 |
| ローマ字の候補順位、探索範囲の拡大 | RomanRankWeights、RomanWideWeights | 12,200 + 15,400 |
| 複数の手掛かりと追加候補の評価 | RomanJointWeights、RomanReserveWeights | 19,400 + 22,600 |
| 競合候補、文字抜け、数字キーの誤打鍵 | RivalRankWeights、OmissionWeights、NumberRankWeights | 26,600 + 45,800 + 18,600 |
| QWERTY グライドの追加候補、短い語の評価 | GlideRankWeights、BriefRankWeights | 17,800 + 21,000 |
| 上記の軌跡索引と短い語のデータ | PathData、BriefData | 1,087,692 + 5,887 |
| 12キーのかな・ABC の行や方向、濁点や小文字などの候補順位 | FlickRank12、32、64（軽量、標準、詳しく調べる） | 1,644 + 5,644 + 15,372 |
| 12キーの補正、グライド入力で共用する辞書 | FlickKanaData、FlickLatinData | 668,389 + 445,983 |
| 方言の候補と誤補正の抑制 | RegionalExpansion の計上分、各配列の辞書と規則を併用 | 95,172 |
| 英語 QWERTY の誤打鍵 | 辞書とキー配置、編集距離 | 専用モデルなし |
| タップ位置調整、個人学習、待ち時間、検索欄の制御、補正後の再変換、削除と復元、ベンチマーク | 統計・規則・既存エンジンを利用 | 専用モデルなし |

[RomanNet.BUILT_IN_BYTES](../extensions/panta-extension/src/main/java/dev/mozkey/bridge/RomanNet.java) の合計は **7,850,582 B**（重み 4,574,688 B、辞書・索引等 3,275,894 B）。QWERTY の「詳しく調べる」は標準と大型を段階的に使い、主モデル合計は 4,312,616 B。12キーは3種類のうち1種類を使う。処理量の選択は推論と探索範囲に関わり、同梱サイズや Zenz には影響しない。QWERTY の軽量ではグライドの追加候補が止まる。Sumire の基本機能は別設定。

## チュートリアルでの測定

「日本語入力」→「使い方」→「補正の速さを測る」→「測定する」。チュートリアル終了画面からも開ける。端末内の固定例を配列ごとに10件用意し、各設定で1周の準備後に3周する。入力履歴や個人辞書は測定に使わない。画面を離れたら中断する。

- [CorrectionBenchmark](../extensions/panta-extension/src/main/java/dev/mozkey/bridge/CorrectionBenchmark.java) は候補検索の中央値と90パーセンタイル（30件の速い順で27番目）を表示する。後者が35 ms以下の設定から最も詳しいものを選ぶ。35 ms は目安。キーボードの描画や入力から表示までの時間、精度、消費電力は測らない。
- 測定は配列ごとに9秒を目安に打ち切り、完了した段階を使う。QWERTY の大型は Android 13 以上、総メモリ 5.5 GB 以上、低 RAM 端末の指定なし、Java ヒープの余裕 48 MiB 以上を条件に測る。メモリ不足時は測定を見送る。軽量でも基準を超えた場合には再測定を案内する。
- 配列ごとの「適用」を押したときだけ処理量を変更する。補正や学習をオンにはしない。

## 40,012 B の軽量モデルを更新する前の比較

現行の QWERTY 軽量モデルの出力記録は 2026-12-28 20:01 JST（SHA-256 `89ecf24ea544444394b1ce3d36fb3606a8cbd5ffdba264dde4b2083abfcaa070`）。12キーの軽量順位モデルは 2026-12-30 00:19 JST。どちらも公開フォークへの取り込み日とは異なる。標準のローマ字モデル（幅160）は大型（幅384）から蒸留済み。

QWERTY で、同じ軽量モデルを出発点に、通常の追加学習と大型の予測を28%混ぜる蒸留を1条件ずつ比べた。誤り生成前に読みを分割し、訓練側139,704読みから共通の合成例1,228,800件を使用した。端末の履歴は使っていない。両方とも同じ形式とサイズに量子化し、製品の候補生成経路で固定セット（13区分 × 1,800件）を評価した。

| 合成評価 | 現行 | 通常の追加学習 | 蒸留あり |
|---|---:|---:|---:|
| 誤り9区分で修正が必要な16,111件の第1候補正解 | 8,157 | 8,459 | 8,167 |
| 同じ対象の上位2候補正解 | 8,499 (52.75%) | 8,788 (54.55%) | 8,506 (52.80%) |
| 1文字抜け（1,779件）で上位2候補正解 | 654 | 861 | 755 |
| 2文字抜け（1,800件）で上位2候補正解 | 111 | 174 | 160 |
| 文字の順序違い（1,800件）で上位2候補正解 | 1,178 | 1,035 | 987 |
| 誤り9区分で誤候補に高確信判定 | 3 | 3 | 3 |
| 正しい単語・複合語（計3,600件）を高確信で誤変更 | 0 | 0 | 0 |

誤り9区分から入力時点ですでに正解の89件を分母から外した。残り4区分は正しい語、正しい打鍵、入力途中、複合語。高確信判定は候補エンジンの出力であり、実際の自動確定数は未測定。両試作とも文字抜けは改善したが、転置が悪化したため重みの入れ替えを見送った。蒸留の効果を切り分けるには通常の追加学習を対照にする。次の試験では転置を含む元の分布を維持し、誤りの種類別に蒸留の比重を調整し、新しい独立セットと低性能実機で再評価する。

### 検証手順

[準備手順](README.md) に従い JDK 21、Android SDK、Python を用意する。次のコマンドで画面、判定、キャンセル、両配列の実測経路を検査し、辞書のみから固定セットを再構築して現行の軽量版を評価できる。Linux または WSL でリポジトリのルートから実行する。出力先は空にする。

```bash
bash qwerty-tools/prepare-tests.sh
bash gradlew -p qwerty-tools --max-workers=3 testBundle jar
bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.CorrectionBenchmarkTest
python3 qwerty-tools/prepare_eval.py local-build/eval
java -XX:ActiveProcessorCount=2 -Xmx900m -cp local-build/eval/classes:qwerty-tools/build/libs/panta-mozkey.jar \
  dev.mozkey.bridge.BlindEval patches/src/main/resources/panta/meltype/meltype_dict.zip local-build/eval/blind-v3.tsv lite
```

追加学習の再現には別途 PyTorch、NumPy と、学習時の量子化前のチェックポイント2個が必要。チェックポイントはリポジトリに含まない。入力のハッシュは [distill_lite.py](distill_lite.py) が検査する。[compare_lite.py](compare_lite.py) は試作を一時ディレクトリで評価し、製品の重みを書き換えない。ハードウェアや学習環境によって結果は変動し得る。

```bash
python3 qwerty-tools/distill_lite.py local-build/eval/words.tsv "$STUDENT_PT" "$TEACHER_PT" local-build/paired
python3 qwerty-tools/compare_lite.py local-build/eval/blind-v3.tsv local-build/paired
```
