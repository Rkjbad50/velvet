# VELVET

[![Version](https://img.shields.io/badge/version-v2.0.6-orange.svg)](https://github.com/Rkjbad50/velvet/releases)
[![Platform](https://img.shields.io/badge/platform-Android%209%2B%20(API%2028%2B)-green.svg)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE)

An ad-free Android music streaming and offline playback app built with Kotlin, Jetpack Compose, and Media3.

---

## Current Release — v2.0.6 (Build 414)

VELVET v2.0.6 rebuilds Smart Shuffle from the ground up with dithered artist spacing, strict 3:1 weaving, JioSaavn seed resolution, a Settings toggle, and a Spotify-style Queue UI — plus multi-artist **Go to artist** support, clickable Now Playing artist links, and direct 1-swipe previous track navigation.

### What's New in v2.0.6

- **Rebuilt Smart Shuffle Engine** — Dedicated `SmartShuffleEngine` with `EngineOrigin.Smart` tracking, rotated fresh seeds, cooldown/dedupe filtering, Martin Fiedler dithered artist spacing, and strict 3:1 recommendation weaving.
- **Clear `✦ Smart` Pill Badge & Highlight** — Smart addon tracks in the queue now stand out immediately with an accent-tinted pill badge and subtle row tint.
- **One-Tap `+` Save to Active Playlist** — Tap **`+`** on any Smart addon track in the queue to save it directly to the active user playlist; the icon smoothly flips to **`✓`** with haptic feedback and toast confirmation.
- **Multi-Artist Go to Artist & Clickable Subtitle Links** — Multi-artist tracks now open a clean artist picker in the menu, every artist name under the Now Playing title redirects individually (even for JioSaavn tracks without direct URLs), and a fast 3-tier `resolveArtistByName()` resolver handles lookups reliably on a surviving scope.
- **Direct 1-Swipe Previous Track** — Swiping previous on Miniplayer and Now Playing cover art jumps straight to the previous track in one swipe, while the Previous button keeps its `>3s` restart-to-`00:00` behavior.
- **JioSaavn Seed Resolution** — Automatically resolves `js_*` JioSaavn track IDs to YouTube videoIds before fetching recommendations so Smart Shuffle works smoothly on mixed playlists.
- **Include Smart Shuffle Toggle** — Added a Playback Settings switch to enable or disable Smart Shuffle recommendations anytime.

### Previously in v2.0.5 (Build 405)

VELVET v2.0.5 upgrades JioSaavn resolution with automatic 3-way endpoint switching (`search.getResults` → `song.getDetails` → `content.getAlbumDetails`) to keep real `AAC 320K` streaming reliable even when one endpoint returns empty, plus updated AndroidX dependencies.

### What's New in v2.0.5

- **Automatic 3-Way JioSaavn Source Switching** — Uses `search.getResults` as the fast primary path and automatically switches to `autocomplete.get` → `song.getDetails` and `content.getAlbumDetails` whenever primary search returns empty or fails, keeping genuine `AAC 320K` streams working seamlessly with YouTube Music as final fallback.
- **Developer Options Toggle** — Added a **JioSaavn album fallback** switch inside Developer Options so the backup resolver can be turned on or off anytime without rebuilding.
- **Updated Core Libraries** — Upgraded `androidx.activity:activity-compose` to `1.13.0` and `androidx.lifecycle` Compose libraries to `2.11.1`.
- **Automatic Backup Off by Default** — Fresh installs keep Automatic Backup disabled until explicitly turned on in Settings.

### Previously in v2.0.4 (Build 402)

VELVET v2.0.4 unifies playback, queue syncing, autoplay, and radio onto a single clean engine path, restores crisp full-resolution cover art on Now Playing with smooth automatic card transitions, fixes audio cache management, and trims ~2,200 lines of legacy code for a lighter, faster app.

### What's New in v2.0.4

- **Single Unified Playback & Queue Engine** — Queue sheet now mirrors the active player timeline 1-to-1 with zero duplicate carry-over across track changes.
- **Strict Autoplay Control** — Turning Autoplay OFF immediately cancels pending refills and removes upcoming auto-queued tracks so playback stops cleanly at the end of the current song.
- **Rebuilt Radio System** — Streamlined manual Song Radio and Artist Radio without the floating radio banner animation. Tapping Quick Play or Because You Listened plays tracks normally instead of forcing radio mode.
- **Full-Resolution Now Playing Cover Art** — Now Playing renders crisp full-resolution artwork (and preloads adjacent tracks at full resolution) while keeping list and grid thumbnails lightweight elsewhere.
- **Smooth Auto Track Transitions** — Automatic track changes during Autoplay and Crossfade animate with a smooth horizontal card slide, fade, and subtle scale transition.
- **Accurate Cache Management** — Settings and Developer Options cache size and clear actions now directly manage the active audio cache.
- **Major Codebase Cleanup** — Removed legacy playback service, dead engine flags, and unused code paths (~2,200 lines removed) for a lighter, more maintainable release (`~8.59 MB`).

### Previously in v2.0.3

- **Rebuilt Playback Engine & Seamless Crossfade** — New `EnginePlaybackService` with `EngineSwapPlayer` deck handoff eliminates track restarts, UI freezes, and audio-focus drops across transitions. Streams JioSaavn `320K AAC` as primary with resilient multi-tier fallback, 403/410 refresh-and-switch recovery, network-loss pause/resume, and single-path `RDAMVM` endless autoplay.
- **Complete Stop on Clear from Recents** — Clearing VELVET from the Android Recents switcher now immediately cancels active tasks, persists the queue, pauses/stops playback, removes the foreground notification, and stops the service cleanly (`android:stopWithTask="true"`).
- **Live Resolved Quality Badge** — Now Playing displays the actual resolved streaming codec and bitrate for the active track (for example `AAC 320K` when streaming from JioSaavn).
- **Redesigned Dynamic Home Screen** — Clean modular `ui/home` architecture powered by live feed shelves, wide **Mixes** cards, circular **Followed Artists**, **Community playlists**, **Trending 20** (Top 3 preview + full Top 20 overlay), **New releases** (2-column grid), and **Because you listened to** (rotates across top recent tracks every 45s with fresh radio recommendations).
- **Smart Recommendation-Driven Speed Dial** — 2-page 3×3 Speed Dial keeps 0–3 recent tracks scattered in non-fixed positions and fills the remaining 15–18 tiles with interleaved recommendations derived from those seeds, automatically refreshing every 3 songs played.
- **Fixed-Height Quick Play Carousel** — Balanced `92.dp` horizontal banner cards with `74.dp` artwork and clean typography (no play button clutter, no stretched heights on long titles).
- **Arrange Home with Drag Handle** — Long-press any section heading or tap **Arrange Home** to hide/restore sections or reorder them smoothly with a triple-bar drag handle.
- **Listening History Fix & Faster Parallel Lyrics** — Fixed `EnginePlaybackService` history recording (`addRecent` + session history with crossfade dedupe), and parallelized multi-source lyrics fetching with disk caching and automatic preloading.
- **Codebase Cleanup & Size Optimization** — Pruned 984 lines of dead legacy Home code, R8-minified and resource-shrunk release build (`~8.57 MB`).

### Previously in v2.0.2

- **Rendition-Safe `v4` Cache Keys** — resolves and pins the stream rendition (`v4:<id>:<rendition>`) *before* `CacheDataSource` opens, rejects mid-stream rendition switches, cleans legacy `v3:` entries on startup, and recreates the `MediaSource` cleanly on reload.
- **Crossfade Safety & Equal Buffers** — aborts blend/swap if the incoming deck is unready or errored, and shares a single `buildLoadControl()` (`45s/120s`, `16 MB`) across both decks.
- **403 Fallback Order & JioSaavn Retry** — YouTube fallback tries `ANDROID_VR → NewPipeExtractor → VisionOS` with `httpCode` / `posMs` logging; JioSaavn `resolve()` retries once after `400ms` on transient failure.
- **Calm Left-to-Right CD Breathing Waves** — Home pill CD card waves now originate directly from the **left Spinning CD** and breathe slowly outward left-to-right (`6.4s` sweep, `3.8s` breathing glow).
- **Tighter Lyrics Loading & Live Sync** — unified `SyncedLyricLineBody` with `FullLyrics`'s `+300ms` lead-in helper, added `[mm:ss:xx]` LRC parsing, filtered blank timestamp lines, added short-title fallback queries, and relaxed edit-variant duration matching (`<15s`, then `<30s`).
- **Healing & Diagnostics** — 5-minute expiry on `skipped` healing state, `PauseReason` & `QueueEnded` diagnostic logs, and safe unused-import/warning cleanup.

### Previously in v2.0.1

- **Rich Search Recents & Swipe Actions** — tapped songs, artists, albums, playlists, and queries persist in `searchRecents` (deduplicated, capped at 20, backward-compatible with legacy queries). Swipe **RIGHT** on a recent song to add to **Queue**, swipe **LEFT** to open the **Playlist picker**, plus quick Like toggle, individual remove, and Clear recent searches.
- **Pill-Shaped Home Now Playing Card** — compact `94.dp` stadium/pill card with a flush edge-to-edge **left-mounted Spinning CD**, generous `26.dp` breathing gap, crisp left-aligned `• NOW PLAYING` / Title / Artist, a **concentric `52.dp` frosted-glass Play/Pause button** on the right, and continuous GPU-accelerated right-to-left bleeding gradient waves (zero per-frame `Brush` allocation). Toggleable via **Settings → Home Now Playing card**.
- **Portrait Orientation Lock** — locked `MainActivity` to portrait orientation (`android:screenOrientation="portrait"`) for consistent phone layout polish.
- **UI Smoothness & Hang Prevention** — ping-pong **crossfade deck reuse** eliminates per-track `ExoPlayer` build/release stalls on the main thread; `SpinningCdArtwork` respects **Reduce animations** and pauses while buffering; relaxed Now Playing position polling (`140ms → 250ms`) cuts redundant state updates.
- **Stream Fetching Hardening** — `js_<id>` streams unavailable on JioSaavn now fall back via YouTube Music search into the YouTube cascade (`VISIONOS → ANDROID_VR → NewPipeExtractor`); rendition-aware cache eviction prevents byte-mismatch source errors; `ANDROID_VR` drops candidates when JS deobfuscation fails instead of playing raw throttled URLs.
- **Live Lyrics Translation & Legacy Android 9+** — automatic device-language lyrics translation inside Fullscreen Lyrics (`LyricsTranslator`), primary-artist LRCLIB fallback, and `minSdk 28` (Android 9 Pie+) support.
- **Rebuilt Offline Downloads** — dedicated `FileDataSource` offline playback, magic-byte audio container validation with 1x failover retry, system notification progress/completion (`DownloadNotificationManager`), Library `"Offline"` playlist chip, and `forceReload` when switching an active online track to offline.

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
- **SDK:** `minSdk 28` / `compileSdk 37` / `targetSdk 36`

---

## Install

Download the latest signed APK from [GitHub Releases](https://github.com/Rkjbad50/velvet/releases/latest) on an Android 9+ device.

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
