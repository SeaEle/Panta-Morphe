# Android 実機での日本語 QWERTY 補正比較

同じ端末で既存の重みと新しい PQR2 候補を比較する。公開ソースの JAR と ARM64 推論ライブラリから一時的なテスト専用アプリを作る。端末ごとに同じ合成データを使い、各モードは毎回新しいプロセスで実行する。アプリには入力メソッド、画面、要求権限がなく、インストール済みのキーボードや入力履歴にはアクセスしない。テスト用の署名鍵は一時生成し、測定終了時にアプリをアンインストールする。

## 実行

Android 9 (API 28) 以上の ARM64 実機、ADB、JDK 21、Python 3.11 以降、Android SDK 36 とビルドツールを使用する。[ビルド手順](../README.md) の JAR と評価辞書を用意し、NDK r30 で ARM64 ライブラリを作成する。次の例はリポジトリ直下で実行する。端末のシリアルと機種名は対象の実機と一致させる。出力ファイルには未使用のパスを指定する。

```bash
bash gradlew -p qwerty-tools --max-workers=3 jar
python3 qwerty-tools/build_arm64.py "$ANDROID_HOME/ndk/30.0.16248370"
python3 qwerty-tools/prepare_eval.py local-build/eval
python3 qwerty-tools/devicebench/bench.py \
  --android "$ANDROID_HOME/platforms/android-36/android.jar" \
  --tools "$ANDROID_HOME/build-tools/36.0.0" \
  --jar qwerty-tools/build/libs/panta-mozkey.jar \
  --native patches/src/main/resources/panta/libs/arm64-v8a/libpanta_roman.so \
  --dict patches/src/main/resources/panta/meltype/meltype_dict.zip \
  --schedule local-build/eval/blind-v3.tsv \
  --serial "$SERIAL" --device "$MODEL" \
  --modes lite,light,standard,full,next --per-profile 36 --rounds 2 \
  --lite "$LIGHT_BIN" --full "$NEXT_BIN" --output local-build/device.jsonl
```

既存版だけを測る場合は `--modes lite,standard,full` を指定して `--lite` と `--full` を省く。ADB または JDK が PATH にない環境では `--adb` に実行ファイルを、`--jdk` に JDK のルートを指定する。複数台で測定する場合は各ホストでビルドする。署名鍵やインストール済み APK の転送は不要。

| モード | 主モデル | 追加推論 |
|---|---|---|
| lite | 内蔵 PQR2、幅96（超軽量） | なし |
| light | --lite で指定した PQR2、通常探索 | なし |
| standard | 内蔵 PQR2、幅160 | なし |
| full | 内蔵 PQR2、幅160 | 内蔵 PQR2、幅384 |
| next | 内蔵 PQR2、幅160 | --full で指定した PQR2 |

## 結果の読み方

- JSON Lines の先頭行にデータ、候補、ライブラリ、JAR のハッシュを出力する。続く行はモード別・測定回別の集計。偶数回は起動順を反転する。
- `blind-v3.tsv` のハッシュを確認し、13区分それぞれの末尾4件、計52件で準備する。測定には各区分の先頭から指定した件数を交互に使用する。既定は36件ずつ、計468件。同じ行を繰り返した場合、精度の分母に重複を加えない。
- `quality.need` は誤入力9区分で修正が必要な件数。`first` は第1候補、`hit` は上位2候補の正解数。`autoWrong` は第1候補を高確信で誤った件数。残り4区分の正しい読みと打ちかけの対照例が `controlExact`、追加候補ありは `extra`、高確信の誤変更は `changed`。実際の自動確定は測らない。
- `query` は辞書と段階的な追加推論を含む同期の候補処理全体。`primary` と `secondary` は固定10文字列4種類に対する各ネットワーク単独の推論。候補処理は必要に応じて推論を省くので、単独計測の合計とは一致しない。`arm64` は測定後もネイティブ経路が有効だったかを示す。
- 単位はマイクロ秒。`wall` は経過時間、`cpu` は呼び出しスレッドの CPU 時間。p50 と p95 は順位を切り上げて求める。`above35ms` は経過時間が35 msを超えた件数。`weightsLoad_us` は重みの読込・展開、`coldFirst_us` はこれに辞書準備と初回の候補検索を含めた時間。キーボード描画・文字の確定・文章再変換は含まない。
- `baselinePssKiB`、`warmPssKiB`、`endPssKiB` は重み読込前、準備直後、測定直後の一時アプリ全体の PSS。メモリ回収、JIT、端末負荷の影響を受けるため、別プロセスでの実運用メモリや最大値とは区別する。結果の保存先には個人の入力データや端末のシリアルを記録しない。
