# Mesh のビルドと検証

基点は [Panta-Morphe v1.12.0](https://github.com/nanbeimerco/Panta-Morphe/tree/v1.12.0) です。拡張のソースと合成試験は [panta-extension](../extensions/panta-extension/src) にあります。以下のコマンドはリポジトリのルートから実行します。

## キーボードの試験

Linux または WSL で JDK 21、Android SDK 36、Python 3.11 以降を用意し、`ANDROID_HOME` を Android SDK のディレクトリに設定します。SDK のコマンドラインツール、curl、unzip、sha256sum を使用します。初回は依存ライブラリを取得します。

```bash
bash qwerty-tools/prepare-tests.sh
bash gradlew -p qwerty-tools --max-workers=3 testBundle jar
bash qwerty-tools/test-bundle.sh
python3 qwerty-tools/prepare_eval.py local-build/eval
```

- Robolectric を使い Android 14 相当の環境で、入力欄、タッチ、設定画面、変換候補と確定を試します。端末や利用者の入力データは使いません。
- `prepare_eval.py` の出力先には空のディレクトリを指定します。辞書の読みを分割してから合成誤りを作り、辞書と評価用ファイルのハッシュを検査します。開発用サンプルの動作確認を含みます。補正精度の改善を証明する試験ではありません。
- テストの範囲を絞る場合は、たとえば `bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.EnterKeyTest` を実行します。

### 助詞を挟まない複数文節の補正

日本語 QWERTY の拡張補正とモデルを有効にすると、表示と読みが文節ごとに一致する場合に、漢字で終わる前半を残して、末尾の未変換部分に候補を出します。候補を選ばず確定すると元の表示を維持します。英字キーの置換傾向を別の語にも適用するには、異なる入力で同じ置換を選んだ実績が必要です。

上記の評価ファイルを用意した後、次のコマンドで再現できます。

```bash
MESH_REPLAY=local-build/eval/test.tsv MESH_SAMPLES=200 bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.QwertyInputTest
```

固定した5種類の漢字の前置きと、辞書から抽出したローマ字の読みを2文節に分けて渡します。末尾の正しい入力、隣のキー、文字抜け、余分な打鍵、転置、隣のキー2か所の6条件を比較します。個人学習はオフです。結果の `hit` は正解を含む候補、`top` は先頭候補が正解、`offered` は候補が出た入力、`prefixLost` は前半を変える候補が1件以上出た入力、`auto` は候補を選ばずに確定して表示と異なった入力の件数です。実機の文節分割や、日常入力全般の精度はこの試験では測れません。

### 日本語 QWERTY の境界付近の連続タップ

「キーの境界付近のタップを考慮」と日本語の拡張補正が有効な場合、左右の隣接境界と数字段の下端を調べます。通常の候補計算に加え、直近16打のうち最大3か所の境界を使います。候補を追加する条件は、入力中の読みのローマ字表記と打鍵の種類・位置が整合し、辞書または活用から復元できる読みが一つに絞れることです。復元した語は手動で選びます。既に変換された末尾を見直すのは、文節の表記と読みが一致し、数字が音節に混入した場合や複数の境界から活用語尾を復元できる場合に限ります。座標や入力履歴はこの処理で保存しません。

上記の辞書分割とビルドを済ませた後、同じ試験コードと評価ファイルで変更前後を比較できます。

```bash
JAVA_TOOL_OPTIONS="-Dmesh.rimSeed=801003 -Dmesh.rimPairs=true" \
  MESH_REPLAY=local-build/eval/test.tsv MESH_SAMPLES=320 \
  bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.QwertyInputTest
```

`replayBoundaryTaps` はローマ字8〜14打の語を固定順に抽出し、テスト用キーの表示枠にタッチを送ります。変換前の読みを合成して入力欄に渡し、非同期処理の終了後に候補と未選択での確定を調べます。個人学習はオフ、補正モードは自動です。

- `clean` は正しい語、`centre` と `one` は同じ隣接キー誤りをキー中央と境界付近で入力する条件、`two` は隣接キー誤り2か所、`digit` は数字段への誤り1か所です。いずれも他のキーに軽い位置ずれを加えます。
- `hit` は候補内の正解、`top` は先頭の正解、`offered` は候補が表示された件数です。`changed` は未選択で原文から変わった確定、`correct` は正解と一致した確定、`wrong` は変更後に不正解だった確定を数えます。`pairs` は比較用の正解候補の有無を順番に示します。
- Gboard や Zenz の実機による読みや文節の決定は含みません。実際の文章の誤字率とは区別して評価してください。

同じ合成試験のテストクラスで、変更前の `fb7b518` と変更後の拡張クラスを入れ替えて比較した結果です。各条件は320件です。異なる条件間では対象語が一部重なります。

| 条件 | 変更前の正解候補 | 変更後の正解候補 | 変更後の先頭正解 | 正解候補を失った件数 |
|---|---:|---:|---:|---:|
| 隣接キーの中央 | 259 | 259 | 253 | 0 |
| 隣接境界1か所 | 248 | 260 | 255 | 0 |
| 隣接境界2か所 | 183 | 216 | 208 | 0 |
| 数字段 | 306 | 307 | 306 | 0 |

正しい語では両版とも2件に候補が出て、未選択での変更は0件でした。誤入力の条件でも未選択の自動修正件数は変わらず、中央と境界1か所で各1件、その他は0件でした。候補を選ばない場合の誤った自動修正は全条件で0件でした。

## パッチのビルド

[CI](../.github/workflows/ci.yml) では本家配布の日本語エンジン v37 とグライド関連ファイルを取得し、SHA-256 を照合します。フォーク上で手動実行する場合は Actions の **CI** を選択します。Release は配布用の別ワークフローです。

ARM64 の推論高速化には Android NDK r30 を使います。ローカルでは次のコマンドでライブラリを生成し、ページ境界、JNI の公開シンボル、浮動小数点の演算を検査できます。ライブラリがない場合は Java で推論します。

```bash
python3 qwerty-tools/build_arm64.py "$ANDROID_HOME/ndk/30.0.16248370"
```

本家のビルド用プラグインの取得には GitHub Packages の読み取り権限が必要です。ローカルでフルビルドする場合は CI と同じリソースを用意し、認証情報をリポジトリの外で設定してから次を実行します。

```bash
bash gradlew :patches:test :patches:generatePatchesList --no-daemon
bash gradlew :patches:buildAndroid --no-daemon
```

パッチは `patches/build/libs/` に出力されます。上のキーボード試験単体では、パッチの適用、実機での入力、ネイティブエンジンの応答時間を検証できません。

## モデルの開発

通常のビルドにはソースに同梱した量子化済みモデルを使います。再学習は不要です。

| 目的 | 関連するファイル |
|---|---|
| 辞書の分割と合成入力 | [prepare_eval.py](prepare_eval.py)、[TrainingWords.java](TrainingWords.java)、[freeze_eval.py](freeze_eval.py) |
| ローマ字の入力誤り | [train_edits.py](train_edits.py)、[train_gpu.py](train_gpu.py)、[hard_edits.py](hard_edits.py)、[train_pair.py](train_pair.py) |
| 候補の順位付け | [RankDataset.java](RankDataset.java)、[train_rank.py](train_rank.py) |
| 12キー | [build_flick.py](build_flick.py)、[FlickDataset.java](FlickDataset.java)、[train_flick.py](train_flick.py) |
| 方言候補 | [regions.py](regions.py)、[dialect_forms.py](dialect_forms.py)、[dialect_conversation.py](dialect_conversation.py) |
| Java への組み込み | [embed_model.py](embed_model.py)、[embed_rank.py](embed_rank.py)、[embed_flick.py](embed_flick.py) |

学習には NumPy と PyTorch を使います。学習用コードには個別の実験用ツールを含みます。各モデルの学習時の中間ファイルや環境一式を配布するものではありません。辞書と地域表現の出典は [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) に記載しています。

## 本家への追従

このフォークでは `origin` が公開先、`upstream` が本家です。更新前に本家のリリースと main を確認し、同等の動作を持つ処理は本家に統合します。設定の引き継ぎ、候補と確定の違い、保護された入力欄、入力先が変わった場合を合成試験で確認します。

開発の区切りごとに変更内容と試験を確認し、ソースと再現手順をコミットしてフォークに反映します。個人の入力内容、診断記録、端末識別子、認証情報、署名鍵、APK は含めません。
