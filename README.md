# Clawd Stickers for Android (WhatsApp & Telegram)

Open-source Android app that downloads official Clawd sticker repositories directly onto your phone, converts them **100% on-device**, and exports them straight into **WhatsApp** and **Telegram**.

No sticker media is bundled in this repository — everything is fetched straight from the upstream GitHub sources at runtime.

## Features

- **On-device download from official sources**
  - **Clawd 400** (`khiqwq/clawd-400`, CC BY 4.0) — 400 animated pixel-art GIFs split into 15 packs (max 30 stickers per pack)
  - **ClawdMoji** (`afspies/ClawdMoji`, MIT) — fetches the latest tagged GitHub Release zip (falls back to `v1.0.0`)
- **Pure-Kotlin on-device processing** (zero FFmpeg / native `.so` binaries required)
  - `GifDecoder`: GIF87a/GIF89a decoder with LZW, interlacing, transparency, and disposal methods `0–3`
  - `AnimatedWebpEncoder`: muxes `512×512` animated WebP (`VP8X` + `ANIM` + `ANMF`) under `500 KB` for WhatsApp using Android's native `Bitmap.compress`, plus `96×96` PNG tray icons under `50 KB`
  - `TgsEncoder`: converts pixel-art animations into **vector Lottie `.tgs` stickers** (`512×512`, `60 fps`, `<= 3 s`, strictly `< 64 KB`) using 2D greedy rectangle merging and adaptive resolution/frame fallback for Telegram
- **Animated pack preview & lightbox**
  - Mini 5-sticker preview strip on every pack card
  - Full 4-column animated WebP grid (`AnimatedImageDrawable`) with tap-to-zoom lightbox dialog showing size/format details and sticky export actions
- **Direct WhatsApp export** via dynamic `StickerContentProvider` (`com.whatsapp.intent.action.ENABLE_STICKER_PACK`) with live whitelist status
- **Direct Telegram export** via `FileProvider` (`org.telegram.messenger.CREATE_STICKER_PACK`) with `application/x-tgsticker` `.tgs` files
- **Adaptive shadcn/ui Zinc UI** supporting system light/dark themes and Android 15–17 edge-to-edge insets

## Requirements

- Android 8.0+ (API 26+)
- WhatsApp and/or Telegram installed on the device
- Keep this app installed for WhatsApp stickers to stay available (WhatsApp reads third-party sticker packs from the provider app)

## Build from Source

Requires JDK 17+ and Android SDK (API 36).

```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Licenses & Attribution

- App code: **MIT** (see [LICENSE](LICENSE))
- [Clawd 400](https://github.com/khiqwq/clawd-400) by 风花叶 — **CC BY 4.0**
- [ClawdMoji](https://github.com/afspies/ClawdMoji) — **MIT**

Unofficial fan project. Claude, Claude Code, and the Clawd character are trademarks of Anthropic, PBC.
