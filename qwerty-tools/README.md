# Mesh のビルドと検証

基点は [Panta-Morphe v1.12.1](https://github.com/nanbeimerco/Panta-Morphe/tree/v1.12.1) です。拡張のソースと合成試験は [panta-extension](../extensions/panta-extension/src) にあります。以下のコマンドはリポジトリのルートから実行します。

## QWERTYだけの提案版を検証する

このフォークの既存の CI を手動実行する場合は、`main` で `qwerty_review` にチェックを入れると、同じリポジトリの `review/qwerty-correction-and-gestures` のソースを検証できます。実際に使用したコミットは「Record the source revision」に表示されます。フォークに本家の配布ファイルを複製せず、本家のリリースから取得してハッシュを照合します。埋め込みデータの確認、ARM64 ライブラリのビルド、合成入力試験、パッチの試験と `.mpp` の内容確認までを実行します。本家側の CI とは別の実行です。通常のプッシュでは `main` の検証を続けます。

提案版にはフォークの方言モジュールや個人辞書は含まれず、モデルの読み込みとデータが別クラスに分かれています。[review_eval.py](review_eval.py) で評価用の呼び出しを合わせます。入力の作り方、判定条件、モデル本体はそのままです。実験データの準備には JDK 21 と Python 3.11 以上を使います。先に提案版の作業ツリーで `bash gradlew -p qwerty-tools testBundle jar` を実行してください。

```sh
# このフォークのルートで実行。REVIEW はビルド済みの提案版のパス
out=local-build/review-check
python3 qwerty-tools/test_review_eval.py
python3 qwerty-tools/review_eval.py "$REVIEW" "$out"
dictionary="$REVIEW/patches/src/main/resources/panta/meltype/meltype_dict.zip"
python3 "$out/qwerty-tools/prepare_eval.py" "$out/inputs" --schedules-only --dict "$dictionary" --jar "$out/core.jar"
python3 "$out/qwerty-tools/compare_generation.py" "$out/inputs" "$out/results" --workers 2 --dict "$dictionary" --jar "$out/core.jar"
```

空の出力先を使います。結果は `results/comparison.csv` にまとまります。`blind/errors` と `held/errors` の `top2 / need` が上位2候補内の正解率です。`wrongOnError` は誤入力に対する誤った高確信判定、`changedExact` は元の読みを守る試験での誤った高確信判定です。いずれも実際の確定回数とは異なります。実機では [測定手順](devicebench/README.md) のスクリプトと JAR に、それぞれ `"$out/bench/bench.py"` と `"$out/core.jar"` を使い、`--modes lite,standard,full --rounds 2` を指定します。

## キーボードの試験

既定の試験は Android 14（API 34）で実行します。設定画面には Android 9（API 28）と 11（API 30）を指定した互換性試験もあり、同じ手順で実行します。オフラインで ROBOLECTRIC_SDK_DIR を指定する場合は、Robolectric 4.14.1 の実行用 Android 9・11・14 とリソース参照用 Android 15 の JAR を用意してください。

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

### 設定画面と更新時の引き継ぎ

```bash
bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.SettingsScreensTest dev.mozkey.bridge.TapCoachTest dev.mozkey.bridge.TutorialTest
```

- 「日本語入力」から「打ち間違い補正」「グライド入力と削除」を開き、実際の行とダイアログをタップします。配列ごとに違う値をあらかじめ設定しておき、すべての画面を開いた後も保存内容が一致することを検査します。
- `InputOptions` が、方言を使う配列、QWERTYの処理量、配列別の削除距離を従来のキーと相互変換します。変更時だけ関連する値をまとめて書き込みます。軽量時の大型モデルの設定、削除オフ時の距離は保持します。
- 追加の待ち時間をなくしても本体の変換待ち時間は変更しません。グライド入力をオフにすると、その配列の追加候補を隠します。軽量モード、学習の停止など、設定が効かない条件も確認します。
- 5画面を幅360dpの通常表示と幅320dpのダークモードで描き、`extensions/panta-extension/build/input-settings.png` と `input-settings-night.png` に保存します。

### 補正候補から同音異義語を選ぶ

```bash
bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.QwertyInputTest
```

- 日本語 QWERTY と 12キーで補正候補をタップし、未確定の読みが切り替わることを確認します。Robolectric では端末用ライブラリの応答を模擬します。変換中の一時的な空の応答、新しいタッチによる削除、同じ内容で入力欄を開き直す操作、複数文節の末尾だけの補正も検査します。
- 実機では日本語 QWERTY で打ち間違い補正を有効にし、通常の空のテキスト欄に `kikau` と入力します。3列目に「きかい」が出たらタップし、2列目で最初に選ばれた表記と別の表記（例「機械」から「機会」）を選んで決定します。選んだ表記が一度だけ残り、補正前の文字や改行が追加されないことを確認します。候補が出ない場合は `arigtou` で「ありがとう」→「有難う」も試せます。
- 補正候補のタップでは、文節の表記と読みを照合し、単語登録にも使われる Mozkey の退避・復帰処理で読みを差し替えます。分割が変わった場合は変更位置を含む文節を選びます。学習は端末の設定に従い、変換後の読みと表記を確認してから、入力欄への確定に成功したときだけ反映します。

### 超軽量・標準でのローマ字の文字抜け

日本語 QWERTY でタップ位置を使う補正とモデルを有効にします。`denbangou` と入力すると「でんわばんごう」が候補になります。自動補正をオンにしていても、この追加候補は選んだ場合にだけ反映します。`ohayouzaimasu` では先に出た「おはございます」を動かさず「おはようございます」を追加します。再現試験は `QwertyInputTest.compactModesOfferAMissingSyllableOnlyOnExplicitSelection` です。

フルで使用している辞書の索引を共有し、1か所で1〜2文字が抜けた場合をバックグラウンドで調べます。辞書の正しい綴りや入力途中の接頭部、語尾を足すだけの補完は対象外です。超軽量・標準では補正候補2件に収まらない場合は追加を見送ります。新しい重みや2回目のモデル推論は不要です。

`fd1ce70` から重みを変えずに比較すると、上位2候補の正解は通常の誤入力16,111件で超軽量が13,559件から13,671件、標準が13,652件から13,763件になりました。[文字抜けを重点的に調べる別評価](TEACHER.md) 14,998件ではそれぞれ5,161件から7,672件、5,217件から7,730件でした。両方とも前の上位2候補にあった正解が外れた例は0件でした。これらは合成入力に対する候補の評価です。

### 検索欄とグライド入力

```bash
bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.QwertyInputTest dev.mozkey.bridge.SwipeDeleteTest dev.mozkey.bridge.SettingsScreensTest dev.mozkey.bridge.EnterKeyTest
```

- 以前は補正候補の許可をグライド入力の開始と終了にも要求していたため、検索欄で軌跡が始まらず、1文字だけが入力されることがありました。`EditorPolicy` は明示的な操作と追加の予測を分けます。アプリ名には依存しません。
- 空のテスト欄を2つ用意し、一方を通常のテキスト、もう一方は `EditorInfo.inputType = 0x280011`、`imeOptions = 0x12000002` にします。ライブ変換、日本語QWERTY、グライド入力とグライド軌跡をオンにし、両方で `a → r → i → g → a → t → o → u` を指を離さずになぞります。軌跡と入力結果を別々に確認します。テスト欄では検索や送信を実行しません。
- ホスト試験はネイティブエンジンの準備完了後の判定から、追跡、キャンセル、短い動きの復元までを検査します。両配列の削除をオフにし、補正モデルが未読込の場合も確認します。12キーは専用設定をオンにし、候補を選ぶまで入力欄が空のままであることと選択後に個人辞書が変わらないことを検査します。
- URI、Web入力、フィルタ、候補抑制、自動補完の欄でも、日本語のタップでは変換待ち時間を守ります。追加の打ち間違い補正、個人学習、Gboardへの補正依頼は停止したままです。パスワードや学習禁止欄への切り替え、入力欄の再利用も検査します。確定優先の設定では、最初の操作で未確定の文字を確定し、2度目で検索または移動のアクションを1回だけ渡します。

### 削除キーの左スワイプと復元

```bash
bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.SwipeDeleteTest dev.mozkey.bridge.SettingsScreensTest
```

- 削除キーの DOWN、MOVE、UP を実際の `Glide.Frame` に送り、QWERTY と12キーで文字とカーソルを検査します。長押し、指の揺れ、1回のイベントで複数の境界を越える動き、文頭を越えた後の復元も含みます。
- `EditorPolicy.editable` をグライド入力と共有します。URI、Web の入力欄、フィルタ、候補なし、アプリ側の自動補完に対応します。予測や学習の許可条件は広げません。Android 12 以降の周辺テキストと旧式の取得方法の両方を試験します。
- `SoftCommit` は左側最大192単位と右側最大16単位（UTF-16）を照合します。最大16文節で、最初の境界を使って削除と復元を往復します。変換中だった文節は文字列として復元します。指を離した時点でスワイプ用の参照を破棄し、クリップボードや学習データには保存しません。
- 実機で確認する場合は空の検索欄に「one two three」を入力し、検索は実行せずに2単語削除、1単語復元、全復元を試します。アプリが途中で選択範囲やカーソル位置を書き換えた場合、再送による二重削除を避けるため操作を打ち切ります。

### 助詞を挟まない複数文節の補正

日本語 QWERTY の拡張補正とモデルを有効にすると、表示と読みが文節ごとに一致する場合に、漢字で終わる前半を残して、末尾の未変換部分に候補を出します。候補を選ばず確定すると元の表示を維持します。英字キーの置換傾向を別の語にも適用するには、異なる入力で同じ置換を選んだ実績が必要です。

上記の評価ファイルを用意した後、次のコマンドで再現できます。

```bash
MESH_REPLAY=local-build/eval/test.tsv MESH_SAMPLES=200 bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.QwertyInputTest
```

固定した5種類の漢字の前置きと、辞書から抽出したローマ字の読みを2文節に分けて渡します。末尾の正しい入力、隣のキー、文字抜け、余分な打鍵、転置、隣のキー2か所の6条件を比較します。個人学習はオフです。結果の `hit` は正解を含む候補、`top` は先頭候補が正解、`offered` は候補が出た入力、`prefixLost` は前半を変える候補が1件以上出た入力、`auto` は候補を選ばずに確定して表示と異なった入力の件数です。実機の文節分割や、日常入力全般の精度はこの試験では測れません。

### 日本語 QWERTY の境界付近の連続タップ

「隣の文字も候補に出す」と日本語の拡張補正が有効な場合、左右の隣接境界と数字段の下端を調べます。通常の候補計算に加え、直近16打のうち最大3か所の境界を使います。候補を追加する条件は、入力中の読みのローマ字表記と打鍵の種類・位置が整合し、辞書または活用から復元できる読みが一つに絞れることです。復元した語は手動で選びます。既に変換された末尾を見直すのは、文節の表記と読みが一致し、数字が音節に混入した場合や複数の境界から活用語尾を復元できる場合に限ります。座標や入力履歴はこの処理で保存しません。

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

### 日本語 QWERTY のタップ位置の個人調整

「使い方」から任意で測定できます。最初の10語は91打、追加の10語は119打です。受け取るのは画面内で強調された次の英字に対するタップです。通常入力から正解を推定して位置を再学習する処理はありません。既存の補正選択から得た文字の置換傾向は、測定と同じ方向に限って使います。本家の「打っている途中でも自動で直す」の設定や回数は変更しません。

- `TapCoach` がチュートリアルの表示中に、フォーカス、アプリ、入力欄、学習設定を確認します。ボタンを押した順に両手のタップを処理し、大きく滑った指や遠すぎる位置は除外します。途中でやり直した語の統計を除き、標準コースと追加コースの結果を合算します。
- `TapCalibration` は入力のずれをキーボードのキー幅と高さで正規化します。キーごとの平均とばらつきを使い、少数の観測は配列の同じ側の傾向に寄せます。1回だけのずれでそのキー独自の方向は決めません。調整値の絶対値はキー幅または高さの20%までです。共通のニューラルネットワークの重みは変更しません。
- `TapProfiles` が保存するのは、書式番号4バイト、基準のキー寸法2バイト、26文字の左右・上下の調整値52バイト、破損検出用4バイトです。アプリのバックアップ対象外の領域で縦横を分け、明示的な保存でその向きだけを置換します。ユーザーが変更しなければファイルは作られません。既存の個人学習の1 GB枠から、一時ファイルを含めた領域を差し引きます。
- `TapGeometry` は文字キーの両側の傾向を比べ、実際に接するキーだけを調べます。数字段は下にある対応文字だけを考慮します。中心、曖昧な角、サイズが大きく変わった配列は対象外です。通常の境界補正を優先し、追加の読みは辞書や活用に合うものが一意に絞れる場合に手動候補として出します。
- 「学習済みの語だけ使う」では既存の調整を参照でき、新しく保存できません。「オフ」、履歴利用を禁止した設定、パスワード欄、学習禁止欄では使用しません。「指のずれの調整を使う」のオフで適用を停止できます。「この向きの調整を消す」と「学習データを管理」での全削除を別々に試験します。

#### 再現手順

前掲のビルドと `prepare_eval.py` を済ませてから実行します。

```bash
bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.TapCalibrationTest dev.mozkey.bridge.TapCoachTest

JAVA_TOOL_OPTIONS="-Dmesh.fitUsers=1700" \
  bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.TapCalibrationTest

MESH_FIT_REPLAY=local-build/eval/test.tsv MESH_SAMPLES=840 MESH_FIT_SEED=317473 \
  bash qwerty-tools/test-bundle.sh dev.mozkey.bridge.QwertyInputTest
```

`noisyProfilesAcrossBothHands` は手の左右と各キーのずれの比率が異なる3群で、91打と210打を別々に測ります。計10,200件の合成プロフィールで、測定に使わない新しいタップを同じ順番で比較します。標準、目的キーの片側だけ、両キーを使った場合の順で、誤打鍵で隣の正解キーを拾った回数（`restored`）と、正しい打鍵でも別のキーが候補の検討対象に入った回数（`competing`）を出します。これは辞書での絞り込みより前の評価です。

`replayCalibratedTaps` は測定課題を除外した評価用辞書の8〜14打の語を使います。91打の合成測定を済ませ、個人辞書は読み取り専用、補正は自動、大型モデルはオフに固定します。調整オフ（`off`）、意図と逆方向の調整（`opposite`）、意図と同じ方向の調整（`fit`）で同じタッチイベントを再生します。`hit` は候補に正解を含む件数、`first` は第1候補の正解数、`gain` と `lost` は調整オフからの増減、`differentCommit` は候補を選ばずに確定した文字列が調整オフと異なった件数です。

上の条件での合成試験結果です。各行840件で、両方の境界にまたがる条件は右へのずれを2か所に入れます。

| 入力条件 | 調整オフで正解を含む | 調整後に正解を含む | 第1候補が正解（調整前 → 後） | 正解候補の喪失 |
|---|---:|---:|---:|---:|
| 右隣の左端付近 | 791 | 803 | 759 → 773 | 0 |
| 左隣の右端付近 | 817 | 821 | 796 → 805 | 0 |
| 隣接境界2か所 | 766 | 789 | 713 → 743 | 0 |
| 数字段の下端付近 | 814 | 817 | 808 → 811 | 0 |
| 1段上の文字キーの下端付近 | 811 | 816 | 797 → 805 | 0 |
| 境界付近の5条件 合計 | 3,999 | 4,046 | 3,873 → 3,937 | 0 |
| 対照用の隣接キー中央 | 778 | 778 | 744 → 744 | 0 |

逆方向の調整では、候補に正解が入った件数は各条件とも調整オフと同じでした。別に用意した正しい語840件はいずれも原文のまま確定しました。これを含む5,880件で、調整による未選択の確定文字列の変化は0件でした。誤入力の読みやずれの方向を指定した合成試験です。利用者の実際の誤入力率や自動補正率はこの試験では測れません。

## パッチのビルド

[CI](../.github/workflows/ci.yml) では本家配布のMozkey v38、Zenz v37 とグライド関連ファイルを取得し、SHA-256 を照合します。フォーク上で手動実行する場合は Actions の **CI** を選択します。Release は配布用の別ワークフローです。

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

[教師と蒸留の評価結果](TEACHER_RESULTS.md)、[オフラインの教師と段階的蒸留](TEACHER.md)、[新軽量・次世代フルの学習と比較](GENERATION.md) と [Android 実機での測定手順](devicebench/README.md) も参照してください。これらの比較では、既存のキーボードに試作モデルを上書きしません。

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
