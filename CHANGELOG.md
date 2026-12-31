# Changelog

All notable changes to **VELVET** are documented in this file.

---

## [v2.0.6] - 2027-01-01

### Added
- **Rebuilt Smart Shuffle Engine**: Replaced legacy smart shuffle with a dedicated `SmartShuffleEngine` featuring `EngineOrigin.Smart` tracking, rotated fresh seeds, cooldown/dedupe filtering, Martin Fiedler dithered artist spacing, and strict 3:1 weaving.
- **Settings Toggle**: Added **Include Smart Shuffle** switch under Playback settings (default ON) to opt in or out of Smart Shuffle recommendations.
- **Spotify-Style Queue Badge & Direct Save Button**: Upgraded Smart Shuffle addon tracks in the queue with a clear `✦ Smart` accent-tinted pill badge, subtle row highlight, and a direct **`+`** button that saves the track straight into the active user playlist and animates to **`✓`** (with haptic feedback and toast confirmation).
- **Multi-Artist Picker & Clickable Now Playing Artist Links**: Added an inline `ArtistPicker` for **Go to artist** on multi-artist tracks and made every artist name under the Now Playing title individually clickable (including JioSaavn/no-URL tracks).

### Fixed
- **Go to Artist / Go to Album Lookup Cancellation**: Moved sheet lookups to a surviving `songSheetLookupScope` with `applicationContext` so dismissing the sheet no longer cancels navigation or toasts.
- **Fast 3-Tier Artist Resolver**: Replaced the 7-way `searchAll(...).artists` call (which hid filtered matches inside `allArtists`) with a direct 3-tier `resolveArtistByName()` resolver (direct `searchArtists` → filtered `ARTISTS` tab → relaxed `searchArtists`).
- **Direct 1-Swipe Previous Track**: Swiping previous on Miniplayer and Now Playing cover art now jumps directly to the previous track in one swipe (while keeping the Previous button's `>3s` restart-to-`00:00` behavior intact).
- **JioSaavn Seed Lookup for Smart Shuffle**: Resolved `js_*` JioSaavn track IDs to YouTube videoIds before radio recommendation lookup so Smart Shuffle works reliably on JioSaavn-backed playlists.
- **Clean Toggle-OFF & Timeline Sync**: Preserved `EngineOrigin.Smart` badges across 1-to-1 player timeline sync and cleanly stripped upcoming Smart items when toggling Smart Shuffle off.

---

## [v2.0.5] - 2027-01-01

### Added
- **Automatic 3-Way JioSaavn Resolution**: Keeps `search.getResults` as primary and automatically falls back through `autocomplete.get` → `song.getDetails` and `content.getAlbumDetails` when primary search returns empty/fails, preserving real `AAC 320K` playback with YouTube Music as final fallback.
- **Developer Options Toggle**: Added toggleable **JioSaavn album fallback** switch (`jioSaavnAlbumFallback`, default ON).

### Changed
- **Dependency Updates**: Upgraded `androidx.activity:activity-compose` (`1.9.3` → `1.13.0`), `androidx.lifecycle:lifecycle-viewmodel-compose` (`2.8.7` → `2.11.1`), and `androidx.lifecycle:lifecycle-runtime-compose` (`2.8.7` → `2.11.1`).
- **Automatic Backup Default**: Set `autoBackup` default to `false` (off by default on fresh installs).

---

## [v2.0.4] - 2026-12-31

### Added
- **Full-Resolution Now Playing Cover Art**: Added optional `fullResolution` mode to `Artwork()` so Now Playing and its adjacent preload render at full crisp resolution while keeping list and grid artwork downscaled.
- **Smooth Auto Track Card Transition**: Added smooth horizontal slide, fade, and subtle scale transition (`460ms FastOutSlowInEasing`) on Now Playing cover art during Autoplay and Crossfade transitions without interfering with manual swipes.

### Changed
- **Unified Playback & Queue Engine**: Queue sheet now mirrors the active player timeline 1-to-1 with strict track-switch guarding (no duplicate carry-over).
- **Strict Autoplay OFF Handling**: Turning Autoplay OFF immediately cancels in-flight refills and removes upcoming auto-queued tracks so playback stops cleanly when the current track ends.
- **Rebuilt Radio System**: Replaced legacy radio and floating banner animation with streamlined manual Song Radio and Artist Radio; Quick Play and Because You Listened now play songs normally.
- **Accurate Cache Controls**: Switched Settings and Developer Options cache size and clear actions to the active audio cache (`EngineSongCache`).
- **Major Cleanup**: Deleted legacy `PlaybackService.kt`, `PlaybackEngineFlag.kt`, `RadioNotificationBanner.kt`, and dead legacy code paths (~2,200 lines removed).

---

## [v2.0.3] - 2026-12-30

### Added
- Rebuilt playback engine with seamless zero-restart crossfading and live resolved quality badges.
- Complete stop on clear from Android Recents (`android:stopWithTask="true"`).
- Redesigned modular Home screen, recommendation-driven 2-page Speed Dial, fixed-height Quick Play carousel, and Arrange Home drag reordering.
- Dynamic Browse Moods & Genres corner artwork, AudioFX / UHQ Upscaler wiring with shared crossfade session, and lockscreen / notification artwork and Like button improvements.

---

## [v2.0.2] - 2026-12-30

### Changed
- **Home Pill CD Card Wave Origin & Breathing Pace**: Reversed the glowing wave animation in `SpotlightCard` to originate from the **left CD side** and flow slowly **left-to-right** with a calm breathing cadence (`wavePhase` `6.4s`, `breathing` `3.8s`, softer alpha envelope).
- **Playback Stability Rollup (Steps 2–8)**:
  - **Rendition-safe `v4` cache keys** (`StreamCacheKeys.kt` + `RenditionPin`) resolved before `CacheDataSource` opens, rejecting mid-stream switches and cleaning legacy `v3:` cache keys on startup.
  - **403 Fallback Order Experiment**: Tries `ANDROID_VR → NewPipeExtractor → VisionOS`, with `httpCode`, `posMs`, and `client` logged on `onPlayerError` (never logging full URLs).
  - **Crossfade Safety & Equal Buffer**: Aborts blend/swap if the incoming deck is unready or errored (`A1–A3`) and shares one `buildLoadControl()` (`45s/120s`, `16 MB`) across both decks.
  - **JioSaavn Reliability**: Retries `resolve()` once after `400ms` on transient network failure.
  - **Healing & Diagnostics**: Expires `skipped` state after 5 minutes; logs `PauseReason` and both `STATE_ENDED` `QueueEnded` call sites.
- **Safe Cleanup**: Removed 6 unused imports in `BrowseControls.kt` and 2 compiler warnings in `Library.kt` and `PlayerConnection.kt`.

### Fixed
- **Lyrics Loading & Live Sync**:
  - `NowPlaying.kt`: Unified `SyncedLyricLineBody` with `FullLyrics`'s `currentLine(lines, position)` helper (`+300ms` lead-in) so the compact live lyric line stays tightly synced with fullscreen lyrics.
  - `Lyrics.kt`: Added colon-centisecond LRC timestamp support (`[mm:ss:xx]`), skipped blank separator lines, added short-title fallback query (`Song | Movie` / `Song - Movie`), and added a `<30s` duration fallback after `<15s` when matching edit variants.

---

## [v2.0.1] - 2026-12-29

### Added
- **Rich Search Recents & Swipe Actions**: Persistent `SearchRecentItem` history (`searchRecents`, deduplicated, max 20, synced with legacy `searches`) recording tapped songs, artists, albums, playlists, and queries. Includes Like toggle, individual remove, `Clear recent searches` pill, and synchronous damped-spring swipe gestures on song rows (**Swipe RIGHT → Queue**, **Swipe LEFT → Playlist picker**).
- **Home Pill CD Card & Toggle**: Redesigned `SpotlightCard` as a compact (`94.dp`) stadium/pill card with a flush edge-to-edge **left-mounted Spinning CD**, generous `26.dp` breathing gap, left-aligned typography, a **concentric `52.dp` frosted-glass Play/Pause button** on the right (`21.dp` margin, spring press + haptic), and continuous zero-GC GPU-accelerated bleeding gradient waves flowing right-to-left. Added **Settings → Home Now Playing card** (`showHomeNowPlayingCard`, default ON).
- **Portrait Orientation Lock**: Locked `MainActivity` to portrait (`android:screenOrientation="portrait"`) in `AndroidManifest.xml`.
- **Live Lyrics Translation**: Zero-dependency `LyricsTranslator` with automatic device display language detection (no manual setup), batched requests, LRU caching, and a sleek `Translate` pill inside Fullscreen Lyrics (`NowPlaying.kt`) for both synced and plain lyrics.
- **Legacy Android 9+ Support**: Lowered `minSdk` from `31` (Android 12) to `28` (Android 9 Pie) with all API 29–33 features safely guarded (`lintVitalAnalyzeRelease` verified, zero compromise on Android 12+).
- **Developer Options**: Listed **JioSaavn Stream API (`v4 (web6dot0)`)** inside *Dependencies, APIs & Updates*.

### Changed
- **UI Hang / Freeze Hardening**: Reused the secondary crossfade `ExoPlayer` deck via ping-pong swap instead of building/releasing on every track change (`PlaybackService.kt`); gated `SpinningCdArtwork` on `!LocalReduceAnimations.current` (`HomeScreen.kt`); relaxed `NowPlaying.kt` `rememberPosition(intervalMs = 250)` (`140ms → 250ms`).
- **Now Playing Play/Pause**: Slightly smaller (`0.185f`) with snappier spring response, lighter press shadow, and crisp tap haptic feedback.
- **Speed Dial Polish**: Downscaled 18 Speed Dial tiles (`thumbSized(song.thumb, 360)`) to cut bitmap RAM usage and added damped-spring morphing page indicator dots (`LocalReduceAnimations` respected).

### Fixed
- **Stream Fetching Hardening (3 Gaps Closed)**:
  1. `StreamResolver.kt`: Native `js_<id>` tracks unavailable on JioSaavn now search YouTube Music using the track hint and fall back through the YouTube cascade (`VISIONOS → ANDROID_VR → NewPipeExtractor`) instead of immediately throwing.
  2. `PlaybackService.kt`: Added rendition-aware cache eviction (`cachedRenditionById`) and included `$rendition` on upstream cache keys (`v3:$id:$rendition`) so switching renditions never splices mismatched bytes.
  3. `YouTubeMusicInnertube.kt`: Dropped `ANDROID_VR` candidates when JS deobfuscation fails (`?: continue`) instead of passing raw throttled URLs to ExoPlayer.
- **Fast Swipe Gesture Race**: Moved `.pointerInput` onto the stationary outer `Box` in Search Recents and tracked `dragPx` synchronously inside `detectHorizontalDragGestures` so rapid flicks never drop deltas.
- **CD Rotation During Buffering**: Paused `SpinningCdArtwork` and breathing halo while `PlayerConnection.isBuffering` is true so rotation only runs during active streaming.
- **Lyrics Lookup & Plain Preview**: Added primary-artist fallback for multi-artist LRCLIB queries (e.g., Bollywood duets) and soft italic preview line for unsynced/plain lyrics on Now Playing.
- **Downloads Rebuild (v2.0.1 Final)**: Fixed GET vs POST for JioSaavn/ANDROID_VR/VISIONOS streams, switched offline playback to dedicated `FileDataSource`, added magic-byte audio container validation + automatic 1x failover retry, added Android system notification panel progress/completion (`DownloadNotificationManager`), instant haptic/Toast feedback, Library `"Offline"` playlist chip, and `forceReload` when playing a downloaded track already active online.
- **Setup & UX Polish**: Requested `POST_NOTIFICATIONS` once on Android 13+ setup; disabled accidental artist-name redirects by default in `SongRow` track lists (`artistSubtitleClickable = false`); accelerated Onboarding artist avatar loading (InnerTube JSON first, `chunked(8)`) and resolved any unloaded selected artist URLs in parallel before completing onboarding so none are dropped from Home/Library.
- **Crossfade Volume & Seek Safety**: Added `exo.volume = 1f` safety restore on track transitions and cancelled active crossfades on seek discontinuities to prevent attenuated volume leaking across tracks.
- **Live Upcoming Artwork & Memory Hygiene**: Removed duplicate/blocking guards in `QueueExoAdapter.kt`, stabilized `LiveSyncedLyricLine` composition (`SyncedLyricLineBody`), cleared `LyricsTranslator` cache in `VelvetApp.onTrimMemory`, and cleaned compiler warnings across `AppUpdater`, `ReleaseCheck`, `PlaylistImport`, `DeveloperScreen`, `YouTubeMusicInnertube`, `SearchScreen`, and `Lyrics`.

---

## [v2.0.0] - 2026-12-28

### Added
- **Car + Engine Architecture**: YouTube Music drives catalog, home, search, browse, queue and endless `/next` radio; JioSaavn `320K AAC` is the primary stream engine with automatic YouTube Music fallback (`VISIONOS` -> `ANDROID_VR` -> `NEWPIPE`).
- **Zero-Seek Dual-Deck Crossfade**: Pre-warmed secondary `ExoPlayer` deck blends simultaneously with the outgoing track (`Smooth`, `Linear`, `Bass Swap`), shares the primary audio session for EQ/Boost/UHQ, and swaps active decks without `seekTo()`. Audio focus is restored after deck swap.
- **Browse Rebuild**: Rebuilt Moods & Moments and Genres over native InnerTube parsing with shared `CategoryTopBar` / `CategoryHeroCard`, full-shelf queueing on tap, and synthetic `mood:` / `genre:` entries filtered from Recently Played.
- **Now Playing Polish**: Dynamic proportional layout, `8dp` cover corners aligned to seekbar/title edges, wider M3 seekbar and transport dock icons, read-only flowing karaoke lyrics in italic serif, and Spotify-style queue drag settle physics.
- **Queue & Search UX**: 3-stop queue sheet with drag reorder and swipe actions, direct YT/YTM link paste, and live `VelvetSearch` / `VelvetBrowse` / `FeaturedForYou` discovery stack.
- **Home Layout & Speed Dial**: Moved "Trending now" directly below Speed Dial; Speed Dial now has two swipeable 3x3 pages (18 songs) with page indicator dots, same tap-to-play, long-press menu and impression tracking.

### Changed
- **Search Stack Consolidation**: Removed the unused legacy `UnifiedSearchEngine` / `SearchIndex` / fusion / ranking-policy stack and its dead tests; live search uses `VelvetSearch` + `VelvetBrowse`.
- **Dead Code Cleanup**: Removed unused graph/ranking/autoplay helpers (`GraphRadioEngine`, `DiversitySequencer`, `ReciprocalRankFusion`, `EndlessPlaybackController`, `RankerShadowEvaluator`, `QueueSourceLabel`) and dead `PlayerConnection` refill methods.
- **Project Housekeeping**: Unified naming across the codebase to VELVET-native conventions; archived historical progress logs to `docs/archive/`; refreshed README, AGENT, CODEBASE and RELEASING docs; CI workflow updated to Gradle 9.9.4.

### Fixed
- **Build Restore**: Restored crossfade curve types (`CrossfadeStyle`, `CrossfadeGains`, `CrossfadeCurve`), made queue reorder synchronous through `QueueManager.update`, and fixed `PlaybackService.onTrimMemory` to cancel cleanup safely without nonexistent APIs.

---

## [v1.3] - 2026-12-12

### Added
- **Popularity-Aware Search Ranking (`SearchRanker`)**
  - Added honorific/prefix normalization (`shree`, `shri`, `sri`, `om`, `jai`, `the`, `a`) for query-relevance scoring so iconic originals are not penalized against shorter variants.
  - Added logarithmic play/view-count authority boost and official artist/Topic audio boost, alongside filtering generic/fake channels from the Artists carousel.
- **Same-Composition Blocker (`TrackDeduplicator` & `QueueAutoplayManager`)**
  - Added `extractCompositionKey(track)` to collapse variant covers/remixes/reuploads of the same song across Autoplay and Smart Queue while keeping distinct related tracks.
- **Dynamic Radio & Queue Variety**
  - Integrated YouTube Music dynamic radio (`RDAMVM<videoId>`) candidate fetching, a persistent rolling 60-track `recentSurfacedKeys` freshness penalty, and weighted probabilistic sampling for varied queues across sessions.

### Changed
- **Spotify-Style Queue Sheet & Gestures**
  - Rebuilt Queue Sheet vertical gesture arbitration with strict 3-stop detents (`Closed`, `Half`, `Full`) and velocity-independent single-step transitions so normal drags move cleanly one stop per gesture.
  - Refined horizontal queue row swipes with subtle `6.dp` corner roundness and floating drag-handle (`≡`) track reordering.
- **Settings Organization**
  - Moved **Listening languages** and **Chart region** from *Appearance & Theme* to *Playback*.
  - Audited all Settings toggles and removed irrelevant Developer Options entries and the obsolete queue drag-handle toggle.

### Fixed
- **Search Scroll & Pagination Crash**
  - Fixed fatal crash when scrolling paginated *More from YouTube* results by enforcing unique composite item keys, page-scoped deduplication without mid-scroll re-sorting, an in-flight `isLoadingMoreSearch` lock, null/mixed-type guards, and immutable UI state snapshots.
- **SystemUI / OS Freeze & Touch Latency**
  - Fixed app-induced SystemUI freezes and touch drops by reducing main-thread churn, stabilizing image/network concurrency, and accelerating Artist Radio / Autoplay track loading.
- **Light Mode & Keyboard UX**
  - Fixed Library/Search keyboard IME layout jumps and improved Light Mode switch/contrast visibility.

---

## [v1.2]

### Added
- **Unified Search Engine (`reco2.search`)** with progressive tier-aware results across Songs, Artists, Albums, Playlists, and YouTube.
- **Recommendation & Identity Engine (`reco2`)** with transliteration-safe song identity, source trust tiers, taste memory, skip tracking, and session-context scoring.
- **Home Regional Trending Chart** with language-scoped chart rotation and settings picker.
- **Redesigned Artist Page** with individual artist credits and organized sections.

### Changed
- **Settings Redesign** with compact category index and nested subcategories.
- **Now Playing** cover art swipe gesture and transition polish.

---

## [v1.1]

- Core player stabilization, queue checkpoint reconciliation, progressive cover art caching (`CoverArtCache`), and centralized IME focus handling.

---

## [v1.0-beta]

- Initial public beta release of VELVET with Media3 playback, Equalizer & ULT Bass, lyrics lookup, offline downloads, and Material 3 Compose UI.
