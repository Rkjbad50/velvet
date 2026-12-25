# VELVET

[![Version](https://img.shields.io/badge/version-v1.5-lime.svg)](https://github.com/Rkjbad50/velvet/releases/latest)
[![Platform](https://img.shields.io/badge/platform-Android%2012%2B%20(API%2031%2B)-green.svg)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

An ad-free, open-source Android music streaming and offline playback client built with Jetpack Compose and Media3.

---

## What's New in v1.5

- **ytm-rs Search Engine & UX**: Rebuilt Search from scratch with 7-way parallel `WEB_REMIX` fan-out (`Top result` hero card, `Did you mean` / `Showing results for`, `Songs` with `Play` pill & first 4 tracks, `Artists`, `Albums`, `Videos`, `Playlists`, `Community playlists`, live `Top matches` suggestions, `Show all` pagination, and Search tab re-tap to focus the search bar).
- **Live Moods, Genres & Browse Categories**: Powered by `FEmusic_moods_and_genres` and `FEmusic_moods_and_genres_category` with unified gradient tiles, matching zoom open/close animations (`Route.Mood`), Music Videos rendered and played audio-only, and 2×2 song collage cover fallbacks.
- **Redesigned Artist Page & Anchored Radio**: Modern circular hero portrait (zero stretching), ambient extracted-color header, Play / Shuffle / Radio / Follow actions, Top songs, Albums / Singles, Videos, Featured on, Related artists, expandable bio, and artist-anchored radio (`RDAMVM` / artist mix with audio-only preference).
- **Home Official YouTube Music Shelves & Update Badge**: Live `FEmusic_home` playlists placed directly below Speed Dial as jitter-free flat carousels, plus a subtle red dot on the Settings icon whenever a newer release is available.
- **10-Band Equalizer, Gapless & Jelly Queue Animations**: Redesigned ISO 10-band graphic EQ (`31 Hz – 16 kHz`), `Gapless playback` toggle backed by upcoming-track prefetch (up to 4 GB cache), and softer damped jelly drag-reorder springs.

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
