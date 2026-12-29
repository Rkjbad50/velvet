# VELVET

[![Version](https://img.shields.io/badge/version-v2.0.0-orange.svg)](https://github.com/Rkjbad50/velvet/releases)
[![Platform](https://img.shields.io/badge/platform-Android%2012%2B%20(API%2031%2B)-green.svg)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

An ad-free Android music streaming and offline playback client built with Kotlin, Jetpack Compose and Media3.

---

## Current Release — v2.0.0

VELVET v2.0.0 is a complete playback and discovery upgrade built on two pillars: **YouTube Music for catalog, search, browse and recommendations**, and **JioSaavn 320K AAC as the primary stream engine** with automatic YouTube Music fallback for exclusive or rare tracks.

### Playback

- **Dual-Deck Overlapping Crossfade** — a pre-warmed secondary `ExoPlayer` deck blends simultaneously with the outgoing track across **Smooth** (equal-power), **Linear** and **Bass Swap** curves. Both decks share the primary audio session so EQ, bass boost and UHQ upscaler stay active. At the end of the blend the active deck swaps with zero `seekTo()`.
- **Resilient Stream Resolution** — JioSaavn `320K AAC` direct CDN streams resolve first; YouTube Music falls back through `VISIONOS`, `ANDROID_VR` and NewPipeExtractor with per-video failed-client memory and cache eviction on retry.
- **Gapless-Friendly Prefetching** — upcoming tracks are pre-warmed into a bounded disk cache, with a 3-track ahead stream prefetch.
- **Audio** — 10-band equalizer, bass boost, virtualizer, loudness enhancer, UHQ upscaler (Studio, Bass, Clarity, Studio Vivid) and a sleep timer with volume fade.

### Queue, Radio & Autoplay

- **Single Queue Owner** — `QueueManager` owns the source list, history, current track, user queue and upcoming queue; every mutation targets a unique `qid`. `ExoPlayer` is only a synced view.
- **Endless `/next` Runway** — direct YouTube Music `/next` radio continuation keeps the upcoming runway populated during playback.
- **Recommendation Engine** — taste profile, session vibe, artist-language map, recording identity, official-source trust tiers, composition deduplication, co-play graph and multi-seed radio decide what plays next. Original studio audio only in Autoplay and Radio.
- **Queue UX** — 3-stop queue sheet with drag reorder, swipe actions and removed-track memory that survives shuffle, repeat, autoplay and restarts.

### Discovery & Search

- **Search** — 7-way parallel YouTube Music search, direct YT/YTM link paste, top result, songs, artists, albums, playlists and continuation paging.
- **Browse** — YouTube Music Home shelves, Moods & Moments, Genres and "Featured for you", with shared top bars and hero cards and full-shelf queueing on tap.
- **Artist Pages** — hero, popular tracks, artist pick, releases, featuring, radio and related artists, with individually clickable artist credits.

### Library & UI

- **Material 3 Expressive** — curated dark, light and AMOLED themes, album-art colors, reduce-animations mode and dynamic Now Playing layout with live flowing karaoke lyrics.
- **Local Library** — playlists, liked songs, playlists import/validation/sorting, offline downloads, LRCLIB lyrics and lossless backup/restore.
- **Diagnostics** — crash capture, redacted logs, queue health monitor and a 60-track autoplay soak tester in Developer Options.

---

## Tech Stack

- **Language:** Kotlin `2.5.0`
- **Build:** Gradle `9.9.4`, Android Gradle Plugin `9.5.3`
- **UI:** Jetpack Compose (`BOM 2026.12.00`), Material 3
- **Media:** AndroidX Media3 (`1.12.0-rc02`) — ExoPlayer & MediaSession
- **Networking & Extraction:** NewPipeExtractor (`v0.27.2`), OkHttp (`5.5.1`), Coil (`3.7.0`), nanojson
- **Persistence:** kotlinx.serialization (`1.13.0`), Coroutines (`1.11.0`)
- **SDK:** `minSdk 31` / `compileSdk 37` / `targetSdk 36`

---

## Install

Download the latest signed APK from [GitHub Releases](https://github.com/Rkjbad50/velvet/releases/latest) on an Android 12+ device.

---

## Building from Source

Requires **JDK 17** and the **Android SDK** (`ANDROID_HOME` or `local.properties`).

```bash
gradle :app:testDebugUnitTest   # Unit tests
gradle :app:assembleDebug       # Debug build
gradle :app:assembleRelease     # Signed release (requires local keystore setup)
```

Release builds require `keystore/velvet.jks` with local `keystore.properties` (or `VELVET_KEYSTORE*` environment variables). Signing keys and passwords are **never** committed to this repository.

Local release builds can override the version code and application id:

```bash
BUILD_NUMBER=341 gradle :app:assembleRelease
VELVET_APPLICATION_ID=com.velvet.app.test BUILD_NUMBER=9000 gradle :app:assembleRelease
```

On Windows PowerShell set them as `$env:BUILD_NUMBER="341"` first. Run unit tests and the release build in separate Gradle invocations so R8 has enough memory.

---

## Project Structure

```
app/src/main/java/com/velvet/app/
  data/            extraction, stream resolver, JioSaavn, YouTube/InnerTube, library, backup, updates
  playback/        PlaybackService, QueueManager, crossfade, AudioFx, checkpointing
  recommendation/  autoplay engine, candidate pool, ranking, identity, filtering, graph
  search/          VelvetSearch, VelvetBrowse, FeaturedForYou
  diagnostics/     logs, crash handler, queue health, soak tester
  ui/              Compose screens, PlayerConnection bridge, queue/now playing, settings
app/src/test/      JVM unit tests
docs/              architecture (CODEBASE.md), release guide (RELEASING.md), archive/
```

See [docs/CODEBASE.md](docs/CODEBASE.md) for the subsystem map and [CHANGELOG.md](CHANGELOG.md) for release history.

---

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
