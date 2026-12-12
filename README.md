# VELVET

[![Version](https://img.shields.io/badge/version-v1.3-orange.svg)](https://github.com/Rkjbad50/velvet/releases/latest)
[![Platform](https://img.shields.io/badge/platform-Android%2012%2B%20(API%2031%2B)-green.svg)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

An ad-free, open-source music streaming & offline playback client for Android built with Jetpack Compose and Media3.

---

## Highlights in v1.3

- **Spotify-Style Queue Sheet & Gesture Lock**
  - Strict 3-stop detents (`Closed` / `Half` / `Full`) with velocity-independent single-step transitions so normal drags expand or collapse cleanly without overshooting.
  - Smooth horizontal row swipes (swipe to remove or play next) with subtle `6.dp` rounded edges and floating drag-handle (`≡`) reordering.
- **Popularity-Aware Search & Pagination Stability**
  - Prefix/honorific normalization (`Shree`, `Shri`, `Sri`, `Om`, `Jai`) combined with logarithmic play-count authority and official artist/Topic audio prioritization.
  - Filtered generic/re-upload channels out of the Artists carousel.
  - Fixed pagination crashes with composite list keys, page-scoped deduplication, null-safe mixed-type guards, and immutable UI state snapshots.
- **Dynamic Radio & Anti-Duplicate Autoplay Engine**
  - Core composition fingerprinting (`extractCompositionKey`) prevents same-song cover floods in Autoplay & Smart Queue while preserving distinct related tracks.
  - YouTube Music dynamic radio (`RDAMVM`) integration, rolling `60`-track surfaced history penalty, and weighted probabilistic sampling for fresh queue variety on every session.
- **System Stability & Performance**
  - Eliminated main-thread / SystemUI stalls with throttled progress updates, pooled graphics layers, and bounded image/network concurrency.
  - Faster progressive search results and quicker Artist Radio / Autoplay track loading.
- **Settings & Polish**
  - Moved **Listening languages** and **Chart region** under **Playback** in Settings.
  - Audited Settings options and cleaned up irrelevant Developer Options toggles.

See [CHANGELOG.md](CHANGELOG.md) for the full version history.

---

## Core Features

- **Unified Search** — Fast, tiered search across Songs, Artists, Albums, Playlists, and YouTube results with progressive rendering and pagination.
- **Smart Autoplay & Radio** — Language-, mood-, and artist-aware endless queue generation backed by local taste memory and skip tracking.
- **Audio Engine & DSP** — 5-band Equalizer, **ULT Bass**, 3D sound, loudness enhancer, and self-healing stream resolution via Media3 ExoPlayer.
- **Offline Downloads & Cache** — Persistent audio downloads, configurable streaming cache, and automatic/manual backup & restore.
- **Rich Player Experience** — Adaptive album-art theming, pulse wave visualizer, synced/unsynced lyrics lookup, sleep timer, and Light/Dark themes.

---

## Tech Stack

- **Language:** Kotlin `2.1.0`
- **UI:** Jetpack Compose (`BOM 2024.12.01`), Material 3
- **Media & Audio:** AndroidX Media3 (`1.5.1`) — ExoPlayer, MediaSession, OkHttp DataSource
- **Extraction & Networking:** NewPipeExtractor (`v0.27.1`), OkHttp (`4.12.0`), nanojson
- **Minimum / Target SDK:** Android 12 (API `31`) / API `36`

---

## Installation

Download the latest signed APK from [**GitHub Releases**](https://github.com/Rkjbad50/velvet/releases/latest) and install it on an Android 12+ device.

---

## Building from Source

### Prerequisites

- Android SDK (`compileSdk 36`, `minSdk 31`)
- JDK 17+
- Gradle

### Debug Build

```bash
gradle :app:assembleDebug
```

### Release Build (Bring Your Own Signing Key)

Signing keys and keystores are **not** included in this repository. Provide your own keystore via environment variables or a gitignored `keystore.properties` file:

```bash
export VELVET_KEYSTORE=/path/to/your-release.jks
export VELVET_KEYSTORE_PASSWORD=your_store_password
export VELVET_KEY_ALIAS=your_key_alias
export VELVET_KEY_PASSWORD=your_key_password

gradle :app:assembleRelease
```

### Running Tests & Lint

```bash
gradle :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug
```

---

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
