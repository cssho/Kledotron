# KLEDOTRON

環境の値(センサー、WiFi、端末負荷)を音楽に変える、Android のセミモジュラーシンセ。
画面とソース取得は Kotlin + Jetpack Compose、音声エンジンは Rust。

仕様の基準は SPEC.md。作業の前に、該当する節を読むこと。

## 現在のフェーズ

フェーズ 8(公開準備)。完了したらこの行を更新する。

## コマンド

PowerShell で、リポジトリの直下から実行する。先に環境変数を設定する(PATH の Java は 11 で古く、adb は PATH にない)。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:PATH += ";$env:ANDROID_HOME\platform-tools;$env:USERPROFILE\.cargo\bin"
```

- ビルドと、接続中の全実機へのインストール: `.\gradlew installDebug`(Rust も cargo-ndk で一緒にビルドされる)
- 開発用の版は、名前が「KLEDOTRON dev」、パッケージ名が `io.github.cssho.kledotron.dev`。Play から入れた版と並べて置ける
- ストアに送る形のアプリ: `.\gradlew bundleRelease`(`app/build/outputs/bundle/release/app-release.aab`)。署名の鍵は `~/keys/kledotron` にあり、リポジトリには入れない
- 曲の配信を手元で試す: `.\gradlew installDebug -PsongsUrl=http://127.0.0.1:8978/` で入れ、曲を置いたフォルダで `python -m http.server 8978 --bind 127.0.0.1` を動かし、`adb reverse tcp:8978 tcp:8978` でつなぐ
- ソース層のテスト(PC 上): `.\gradlew testDebugUnitTest`
- 音楽ロジックのテスト(PC 上): `cargo test --manifest-path rust/Cargo.toml -p engine-core`
- Rust の静的チェック: `rust` フォルダで `cargo clippy -p engine-core --all-targets -- -D warnings` と `cargo clippy -p engine-android --target aarch64-linux-android -- -D warnings`
- 接続中の実機の確認: `adb devices`(ワイヤレスデバッグで接続する)
- 実機のログ: `adb -s <端末> logcat -s Kledotron`。画面を離れるたびに、音が途切れた回数(`xrunCount`)と、音声処理の負荷の平均と最大を出す
- MIDI 出力を PC で受けて確かめる: 端末の USB の用途を「MIDI」にして、`rust` フォルダで `cargo run --release -p midi-monitor -- "MIDI function" --seconds 30`。引数を省くと、入力の一覧を出す
- MIDI 機器としての実機テスト: `.\gradlew assembleDebugAndroidTest` の後、テスト用 APK を `adb install -r -t` で入れて `adb shell am instrument -w io.github.cssho.kledotron.dev.test/androidx.test.runner.AndroidJUnitRunner`。**`connectedAndroidTest` は、アプリと保存したパッチを消すので使わない**
- プリセットの音量を PC で比べる: `rust` フォルダで `cargo run --release -p engine-core --example render -- ..\app\src\main\assets\presets\neon.json`

必要なもの: Rust(ターゲット `aarch64-linux-android`)、cargo-ndk、NDK 28.2.13676358。

## 進め方

- SPEC.md の「開発フェーズ」を順に進める。今のフェーズ以外の機能を先回りして作らない。
- 各フェーズの完了条件は実機で確認する。音が正しく鳴っているかは人が耳で確かめるので、確認を依頼して待つ。
- 仕様にない判断が必要になったら、実装の前に質問する。決まったら SPEC.md を直す。
- 動く状態になるたびにコミットする。
- 曲を直したら、曲のファイルの `revision` を 1 つ増やす(SPEC.md の「曲の配信」)。
- アプリの版を上げる時は、`songs/News.kt` の `RELEASES` に更新内容を足し、ストアに出したコミットに `app-<versionCode>` のタグを付ける。

## 守ること

- 音声コールバックの中で、メモリ確保、ロック、JNI 呼び出し、ログ出力をしない。
- 起動時に権限を求めない。位置情報は周辺 WiFi のスキャンを、マイクは「まわりの音」を有効にする時だけ求める。
- minSdk は 31。Android 13 未満では AGSL を使わず、簡易グローに切り替える。
- 音声出力は cpal(AAudio)。oboe クレートは使わない。
- 課金、広告、寄付への導線をアプリに入れない。
- アプリ名は KLEDOTRON と一語で書く。既存の作品の名称、ロゴ、書体、固有の意匠を使わない。

## 確認用の実機

- AQUOS R9 Pro(Android 16)
- Lenovo Yoga Tab 11(Android 12)。性能の下限と、タブレット画面の確認に使う。
