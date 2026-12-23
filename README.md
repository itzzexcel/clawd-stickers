# Clawd Stickers — C++20 Core for Android & iOS (WhatsApp & Telegram)

> Created by **[@itzzexcel](https://github.com/itzzexcel)**

Cross-platform sticker downloader, converter, and previewer powered by a shared **C++20 engine** (`clawd-core` + Google **`libwebp` v1.5.0** + **`zlib`**). Downloads official Clawd sticker repositories directly onto your phone, converts them **100% on-device**, lets you preview every animation live, and exports straight into **WhatsApp** and **Telegram**.

No sticker media is bundled in this repository — everything is fetched from upstream GitHub sources at runtime.

## Download

Grab the latest prebuilt **`ClawdStickers-android.apk`** and **`ClawdStickers-ios-unsigned.ipa`** directly from [GitHub Releases](https://github.com/itzzexcel/clawd-stickers/releases).
- **Android**: install `ClawdStickers-android.apk` (Android 8.0+).
- **iOS**: sideload `ClawdStickers-ios-unsigned.ipa` using AltStore, SideStore, or Sideloadly (iOS 16+).

### Telegram 1-Click Animated Packs (408 stickers)
No bot or app required — tap any link to add directly in Telegram / Nekogram:
- [Clawd 400 · 1/4 (120 animated)](https://t.me/addstickers/clawd_400_1_by_Clawd_stickers_exc_bot)
- [Clawd 400 · 2/4 (120 animated)](https://t.me/addstickers/clawd_400_2_by_Clawd_stickers_exc_bot)
- [Clawd 400 · 3/4 (120 animated)](https://t.me/addstickers/clawd_400_3_by_Clawd_stickers_exc_bot)
- [Clawd 400 · 4/4 + ClawdMoji (48 animated)](https://t.me/addstickers/clawd_400_4_by_Clawd_stickers_exc_bot)

## Architecture

```text
core/                 # Shared C++20 static library (GIF89a decoder, libwebp WebPAnimEncoder, Lottie .tgs + zlib)
  ├── include/        # clawd_core.hpp (C++20 API) & clawd_core.h (C ABI for JNI / Swift)
  ├── src/            # gif_decoder.cpp, webp_encoder.cpp, tgs_encoder.cpp, clawd_c_api.cpp
  └── tests/          # Native CTest suite
app/                  # Android app (Kotlin + NDK/JNI + shadcn/ui Zinc + dynamic StickerContentProvider)
  └── src/main/cpp/   # CMakeLists.txt + jni_bridge.cpp -> libclawd_jni.so
ios/                  # iOS app (SwiftUI + C ABI Bridging Header + WhatsApp/Telegram UIPasteboard exporters)
  └── scripts/        # build_core_ios.sh (cross-compiles clawd-core + libwebp for arm64)
```

## Features

- **Shared C++20 engine (`clawd-core`)**
  - `gif_decoder.cpp`: GIF87a/GIF89a LZW decoder with interlacing, transparency, and disposal methods `0–3`
  - `webp_encoder.cpp`: official Google `libwebp` (`WebPAnimEncoder`) producing optimized `512×512` animated WebP stickers `< 500 KB` for WhatsApp
  - `tgs_encoder.cpp`: 2D greedy rectangle-merging vector Lottie `.tgs` encoder (`512×512`, `60 fps`, `<= 3 s`, strictly `< 64 KB`) compressed with `zlib` gzip for Telegram
- **On-device official source downloads**
  - **Clawd 400** (`khiqwq/clawd-400`, CC BY 4.0) — 400 animated GIFs split into 15 packs
  - **ClawdMoji** (`afspies/ClawdMoji`, MIT) — latest tagged GitHub Release zip (falls back to `v1.0.0`)
- **Animated pack preview & lightbox** on both Android (`AnimatedImageDrawable`) and iOS (`SwiftUI`)
- **3-mode Telegram integration**:
  - **1-Tap Packs (4×120 animated)**: instant `t.me/addstickers/...` links (zero setup, zero flood wait)
  - **Custom Bot API (9×50 animated `.tgs`)**: uploads up to 50 stickers per pack in a single `createNewStickerSet` request with automatic HTTP 429 `retry_after` handling
  - **Direct Small (≤8 animated `.tgs`)**: chunked native intents safe against Telegram/Nekogram Android's `uploadMedia` burst bug
- **Adaptive shadcn/ui Zinc design** (light/dark) with Android 15–17 edge-to-edge insets
- **CI/CD (`.github/workflows/build.yml`)**
  - `cpp-core-tests`: CMake + Ninja + CTest on Ubuntu
  - `android-apk`: NDK + Kotlin debug APK artifact
  - `ios-ipa`: cross-compiles C++20 `clawd-core` for iOS `arm64`, generates Xcode project with `xcodegen`, and uploads `ClawdStickers-unsigned.ipa` (installable via AltStore / SideStore / Sideloadly)

## Build Locally

### C++20 Core Tests
```bash
cmake -S core -B core/build -G Ninja -DCLAWD_BUILD_TESTS=ON
cmake --build core/build -j
ctest --test-dir core/build --output-on-failure
```

### Android APK
```bash
./gradlew testDebugUnitTest assembleDebug
```

## Credits & Licenses

- **Created & maintained by**: **[@itzzexcel](https://github.com/itzzexcel)**
- App, `clawd-core`, & Telegram sticker packs: **MIT** (see [LICENSE](LICENSE))
- [Clawd 400](https://github.com/khiqwq/clawd-400) by 风花叶 — **CC BY 4.0**
- [ClawdMoji](https://github.com/afspies/ClawdMoji) — **MIT**
- [libwebp](https://github.com/webmproject/libwebp) — **BSD-3-Clause**

Unofficial fan project. Claude, Claude Code, and the Clawd character are trademarks of Anthropic, PBC.
