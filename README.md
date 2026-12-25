# VELVET

[![Version](https://img.shields.io/badge/version-v1.5.3-lime.svg)](https://github.com/Rkjbad50/velvet/releases/latest)
[![Platform](https://img.shields.io/badge/platform-Android%2012%2B%20(API%2031%2B)-green.svg)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

An ad-free, open-source Android music streaming and offline playback client built with Jetpack Compose and Media3.

---

## What's New in v1.5.3

- **Mature Reduce Animations Mode (Low-Power & Accessibility)**: Added a system-wide **`Reduce animations`** toggle under **Settings → Appearance & Theme**. When enabled, VELVET eliminates heavy GPU morphs, rounded-corner clips, parallax depth scaling, shimmer shaders, vinyl spin, breathing ambient gradients, equalizer loops, wavy seekbar motion, tactile bounce springs, and tab/route slide transitions for instant, cool, battery-friendly performance on low-powered phones and tablets.
- **14 Curated Predefined Themes**: Replaced the old Light/Dark toggle & accent wheel with a dedicated, responsive **`Theme`** picker screen featuring 14 curated dark, light, AMOLED, and Material dynamic themes (2 columns on phones, 3 on small tablets, 4 on large tablets/landscape) with consistent open/close transitions.
- **Theme-Connected Now Playing Redesign**: Rebuilt Now Playing with a smooth 3-stop artwork gradient harmonized to the active theme, an opaque base layer that eliminates background flash/jitter during track skips, responsive `92%` width cover art, frosted Like button, refined `WavySeekBar`, and theme-matched controls.
- **Cleanup**: Removed unused `AccentColorScreen` and redundant theme helpers (~660+ lines of dead code).

## What's New in v1.5.2

- **Hardened Playback & Multi-Client Self-Healing**: Simplified back to a single clean `ExoPlayer` instance (removed dual-deck crossfade while stabilizing playback). Added 5-minute per-video failed-client blacklisting (`NewPipeExtractor` → `VisionOS` → `InnerTube ANDROID_VR` with `n`-parameter deobfuscation), synchronous IO cache eviction before retry, proper `GET` vs `POST` handling per client, and silent recovery without noisy `"Playback error: Source error"` toast spam.
- **ytm-rs Autoplay & End-of-Queue Continuation**: Primary radio path uses `YtmRsBrowse.radio` (`RDAMVM{id}`, `AUTOMIX_SETTING_NORMAL`, audio-only preference) with automatic end-of-queue continuation (`onQueueExhaustedAutoplay`).
- **Home & Discovery Polish**: Dynamic `"Featured for you"` & `"More from YT Music"` shelves tuned to your language/region, with calmer 60-minute refresh TTLs on non-live shelves so Home stays smooth while `Speed Dial` and `Because you listened to...` remain dynamic.
- **Responsive Now Playing & UHQ Upscaler**: ~95% width responsive cover art layout for phones & tablets, plus a 1-toggle **UHQ Upscaler** audio processor in Sound & EQ.
- **Stability, Security & Performance**: Bounded in-memory caches with `onTrimMemory` cleanup, R8 release obfuscation, fail-closed SHA-256 updater verification, lossless 10-band EQ persistence, and improved accessibility across key screens.

---

## Tech Stack

- **Language:** Kotlin `2.5.0`
- **UI:** Jetpack Compose (`BOM 2026.12.00`), Material 3
- **Media:** AndroidX Media3 (`1.12.0-rc02`) — ExoPlayer & MediaSession
- **Networking & Extraction:** NewPipeExtractor (`v0.27.2`), OkHttp (`5.5.1`), Coil (`3.7.0`), nanojson
- **SDK:** `minSdk 31` / `compileSdk 37.1` / `targetSdk 36`

---

## Installation

Download the latest signed APK from [**GitHub Releases**](https://github.com/Rkjbad50/velvet/releases/latest) on an Android 12+ device.

---

## Building from Source

```bash
gradle :app:assembleDebug       # Debug build
gradle :app:testDebugUnitTest   # Unit tests
gradle :app:assembleRelease     # Signed release (bring your own keystore)
```

Signing keys and keystores are **never** stored in this repository.

---

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
