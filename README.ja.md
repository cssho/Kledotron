# KLEDOTRON

[English](README.md)

まわりの変化を音楽に変える、Android のセミモジュラーシンセです。傾き、光、WiFi の電波、端末の負荷が音を動かします。何が何を動かすかは、指で線を引いて決めます。

![KLEDOTRON](docs/feature.png)

- 内蔵の曲は 13 曲。パッド、アルペジオ、ドラム、ベース、サンプラーで鳴らします
- 音は曲の調に合うので、音楽の知識がなくても演奏になります
- 音階、コード進行、リズムを編集できます
- 録音、録画、BGM、Google Cast、MIDI 出力
- 課金、広告、アカウント登録はなく、起動時に許可を求めません

Android 12 以降(arm64)で動きます。

## ビルド

画面とセンサーは Kotlin と Jetpack Compose、音声エンジンは Rust で書いています。

Android SDK、NDK 28.2.13676358、JDK 17 以降、Rust(ターゲット `aarch64-linux-android`)、[cargo-ndk](https://github.com/bbqsrc/cargo-ndk) が必要です。

```
./gradlew assembleDebug
./gradlew testDebugUnitTest
cargo test --manifest-path rust/Cargo.toml -p engine-core
```

仕様は [SPEC.md](SPEC.md)、デザインの決まりは [docs/design.md](docs/design.md) にあります。

## ライセンス

Copyright (C) 2026 cssho

GNU General Public License バージョン 3 で公開しています。全文は [LICENSE](LICENSE) にあります。正式な条件は英語の [README.md](README.md#license) に書いたもので、以下はその説明です。

- **Google のライブラリ:** Google Cast に使う Google Play 開発者サービスのライブラリは OSS ではありません。組み合わせて配れるように、追加の許可を付けています。
- **作った音楽:** KLEDOTRON で作った音楽、録音、動画は、作った人のものです。内蔵の曲や音が入っていても、商用を含めて自由に使えます。
- **名前とアイコン:** 改造版を配る時は、別の名前とアイコンにしてください。
