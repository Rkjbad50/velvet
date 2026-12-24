# VELVET

[![Version](https://img.shields.io/badge/version-v1.4.5-lime.svg)](https://github.com/Rkjbad50/velvet/releases/latest)
[![Platform](https://img.shields.io/badge/platform-Android%2012%2B%20(API%2031%2B)-green.svg)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

An ad-free, open-source Android music streaming and offline playback client built with Jetpack Compose and Media3.

---

## What's New in v1.4.5

- **Redesigned Now Playing**: Clean dark canvas with uppercase `NOW PLAYING` header and accent underline, large rounded cover art (swipe strictly bounded to artwork), outlined circular heart button, sleek `6.dp` capsule seekbar, bold tactile transport controls, and a hairline-divided bottom dock (`ULT Bass`, `Queue`, `Sleep Timer`).
- **Unified Search, Moods & Genres**: Vivi Music-inspired search flow with pill search bar, direct YouTube/YouTube Music link paste support, and live `FEmusic_moods_and_genres` discovery using a unified gradient tile design (`Browse genres` first, followed by `Moods & moments` and `Genres`).
- **Album & Playlist Fixes**: InnerTube-first loading fixes `"URL not accepted"` errors for `MPREb_` / `OLAK5uy_` / `VLPL` collections, adds embedded playlist ID fallback, and renders **2×2 song collage covers** when collection artwork is missing.
- **Smooth UI & Consistent Settings Transitions**: Fixed scroll wobble in Moods/Genres playlists and unified every Settings sub-page opening/closing animation to match the Accent Color screen.
- **Modernized 2026 Stack & Search Resilience**: Upgraded to `compileSdk 37.1`, `AGP 9.5.3`, `Gradle 9.9.4`, `Kotlin 2.5.0`, `Compose BOM 2026.12.00`, `Media3 1.12.0-rc02`, `OkHttp 5.5.1`, `Coil 3.7.0`, and `NewPipeExtractor v0.27.2`, plus session bootstrap, cooldowns, single-flight dedup, and NewPipe backup search.

---

## Core Features

- **Unified Search** — Progressive search across Songs, Artists, Albums, Playlists, and YouTube Music with live Moods & Genres browsing.
- **Smart Autoplay & Radio** — Language- and vibe-aware endless queue powered by YouTube Music Radio + local taste profile.
- **Audio Engine & DSP** — 5-band Equalizer, **ULT Bass**, 3D sound, and self-healing Media3 ExoPlayer playback.
- **Offline Downloads & Backup** — Persistent audio downloads, streaming cache, and backup/restore support.
- **Customization** — Material 3 Light/Dark themes, accent color wheel, synced lyrics lookup, sleep timer, and Developer Options with live dependency & app health checks.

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
# Debug build
gradle :app:assembleDebug

# Unit tests
gradle :app:testDebugUnitTest

# Release build (provide your own signing key via env vars or gitignored keystore.properties)
gradle :app:assembleRelease
```

Signing keys and keystores are **never** stored in this repository.

---

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
