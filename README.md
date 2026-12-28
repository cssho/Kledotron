# KLEDOTRON

[日本語](README.ja.md)

A semi-modular synthesizer for Android that turns the changes around you into music. Tilt, light, Wi-Fi signal and device load become modulation sources, and you connect them to the sound by drawing lines with your finger.

![KLEDOTRON](docs/feature.png)

- 13 built-in songs, with parts for pad, arpeggio, drums, bass and samples
- Notes stay in key, so you can play without knowing music theory
- Scales, chord progressions and rhythms you can edit
- Audio and video recording, BGM mode, Google Cast and MIDI output
- No ads, no purchases, no account, and no permission requests at launch

Requires Android 12 or later (arm64).

## Build

The interface and the sensors are written in Kotlin with Jetpack Compose. The audio engine is written in Rust.

You need the Android SDK, NDK 28.2.13676358, JDK 17 or later, Rust with the `aarch64-linux-android` target, and [cargo-ndk](https://github.com/bbqsrc/cargo-ndk).

```
./gradlew assembleDebug
./gradlew testDebugUnitTest
cargo test --manifest-path rust/Cargo.toml -p engine-core
```

The specification is in [SPEC.md](SPEC.md) and the design rules are in [docs/design.md](docs/design.md), both in Japanese.

## License

Copyright (C) 2026 cssho

This program is free software: you can redistribute it and/or modify it under the terms of version 3 of the GNU General Public License as published by the Free Software Foundation. It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See [LICENSE](LICENSE) for details.

### Additional permission under GNU GPL version 3 section 7

If you modify this Program, or any covered work, by linking or combining it with the Google Play services client libraries (or a modified version of those libraries), containing parts covered by the terms of the Android Software Development Kit License, the licensors of this Program grant you additional permission to convey the resulting work.

### Your music

The music, recordings and videos you make with KLEDOTRON are yours. You may use them for any purpose, including commercially, even when they contain the built-in songs and samples.

### Name and icon

The license does not grant the right to use the name KLEDOTRON or its icon as the name or mark of another app. Please give modified versions a different name and icon.
