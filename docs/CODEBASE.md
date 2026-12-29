# VELVET Architecture Guide

Technical map of **VELVET** v2.0.0: architecture, playback pipeline, discovery, autoplay engine, UI and offline support.

Package root: `com.velvet.app` (`app/src/main/java/com/velvet/app/`). Main sources: 142 Kotlin files; unit tests: 92 files.

---

## 1. Stack

| Component | Version / Choice |
|---|---|
| minSdk / targetSdk / compileSdk | 28 / 36 / 37 |
| Build | Gradle 9.9.4, AGP 9.5.3, JDK 17 |
| Language & Runtime | Kotlin 2.5.0, Coroutines 1.11.0, Flow |
| UI | Jetpack Compose BOM 2026.12.00, Material 3 Expressive |
| Media | AndroidX Media3 1.12.0-rc02 (ExoPlayer, MediaSession, CacheDataSource) |
| Extraction | NewPipeExtractor v0.27.2, native InnerTube (WEB_REMIX), JioSaavn 320K AAC |
| Networking / Images | OkHttp 5.5.1, Coil 3.7.0, nanojson |
| Persistence | kotlinx.serialization 1.13.0 (JSON files in internal storage) |
| License | GPL-3.0 |

Application id defaults to `com.velvet.app`; override with `VELVET_APPLICATION_ID` for side-by-side test builds. `versionName = "2.0.0"`; version code comes from `BUILD_NUMBER` (default 230).

---

## 2. Project Layout

```
VelvetApp.kt              Application setup, singletons, network callback
data/                     InnerTube/NewPipe extraction, JioSaavn, library, backup, updates, charts
playback/                 PlaybackService, QueueManager, crossfade, audio effects, checkpointing
recommendation/           Autoplay/radio engine, ranking, identity, filtering, graph, sequencing
search/                   VelvetSearch, VelvetBrowse, FeaturedForYou (live discovery stack)
diagnostics/              Logs, crash handler, queue health, soak tester
ui/                       Compose screens, PlayerConnection bridge, queue sheet, now playing
app/src/test/             JVM unit tests (JUnit 4)
docs/                    CODEBASE.md, RELEASING.md, archive/ (historical progress logs)
```

---

## 3. Playback & Queue (`playback/`)

- **`PlayerQueueManager.kt`**: Single owner of playback state: `sourceList`, `history`, `current`, `userQueue`, `upNext`, shuffle/repeat/autoplay, and session-scoped removed sets. Every mutation targets a unique `qid`; `update {}` exposes atomic state changes (used by synchronous queue reorder).
- **`QueuePlayerSync.kt` / `QueueExoAdapter.kt`**: Syncs the logical queue to ExoPlayer; ExoPlayer is only a view of queue state.
- **`PlaybackService.kt`**: Foreground `MediaSessionService`. Runs the dual-deck crossfade: a pre-warmed secondary `ExoPlayer` (no audio focus handling of its own) blends with the outgoing track across Smooth / Linear / Bass Swap curves, shares the primary `audioSessionId`, then swaps the active deck into `MediaSession.player` with zero `seekTo()`. Restores audio focus after deck swap and cancels cleanup jobs safely in `onTrimMemory` (disk cache is a bounded LRU `SimpleCache`).
- **`CrossfadeCurve.kt`**: `CrossfadeStyle`, `CrossfadeGains`, `CrossfadeCurve.gains()` and easing helpers.
- **`PlaybackStateManager.kt`**: Atomic checkpoint store (`persisted_playback_state.json`, temp file + fsync + rename), debounced during playback.
- **`YtQueueEngine.kt`**: Deterministic single-source queue decisions; `shouldRotateSeed` is used by `PlayerConnection`.
- **`AudioFx.kt` / `UhqUpscalerProcessor.kt`**: 10-band equalizer, bass boost, virtualizer, loudness enhancer and UHQ upscaler modes (`STUDIO_VIVID`, etc.).
- **`PlaybackHealingLadder.kt`, `SwipeSettleTracker.kt`, `SleepTimer.kt`, `CoverArtCache.kt`, `CoverArtResolver.kt`, `SongIdentity.kt`, `PlaybackTrackNormalizers.kt`, `DismissedTrackRegistry.kt`, `QueueConsistencyGate.kt`, `TasteProfile.kt`, `MediaItems.kt`**: recovery, gesture physics, fade-out sleep timer, artwork cache, track normalization, dismissal memory, consistency gate and playback taste signals.

---

## 4. Data & Extraction (`data/`)

- **`StreamResolver.kt`**: JioSaavn exact-match `320K AAC` direct CDN first; YouTube Music fallback through `VISIONOS` -> `ANDROID_VR` -> NewPipeExtractor. Per-video failed-client blacklist (5-minute TTL), client health tracking, cache eviction before retry, upcoming-track prefetch.
- **`JioSaavnSource.kt`**: Search/stream resolution, Indic-safe normalization, exact-match scoring, negative cache and client cache invalidation.
- **`YouTubeMusicInnertube.kt`, `YouTubeMusicSearchResults.kt`, `YouTube.kt`**: Native WEB_REMIX search/browse/next/search-bundle parsers (strict + loose), InnerTube client request helpers, channel/playlist parsing.
- **`YtRadioPager.kt`**: Radio continuation paging (`/next`) and server-state preservation.
- **`Library.kt`, `Backup.kt`, `PlaylistImport.kt`, `PlaylistSorter.kt`, `PlaylistNameValidator.kt`, `ContextRecentsManager.kt`, `ListenEvent.kt`**: Library storage, lossless backup/restore, playlist import/validation/sorting, recently played contexts.
- **`Downloads.kt`, `YtDownloader.kt`, `Lyrics.kt`, `LyricsTranslator.kt`**: Offline downloads, downloader, LRCLIB lyric fetching (with primary-artist fallback), and auto-locale batched live lyrics translation.
- **`Models.kt`, `AppDisplayLocale.kt`, `LanguageLocaleConfig.kt`**: Domain models (`Song`, `Playlist`, pure-music heuristics) and system display locale separation from content language.
- **`charts/`**: `ChartRepository`, `ChartParser`, `ChartCountries`, `ChartModels`, `ChartPlayback` for regional trending charts.
- **`ReleaseCheck.kt`, `SemVer.kt`, `AppUpdater.kt`, `UpdateCheckJobService.kt`**: Update check, SHA-256 verification, signing-certificate matching, background update job.

---

## 5. Discovery & Search (`search/`, `ui/SearchScreen.kt`, `ui/ArtistScreen.kt`)

- **`VelvetSearch.kt`**: Live InnerTube search implementation, parallel filtered/unfiltered queries, result merging, continuations and filter parameters.
- **`VelvetBrowse.kt`**: InnerTube home shelves, Moods & Moments, Genres, albums, playlists, artist pages and Song Radio (`RDAMVM{id}`).
- **`FeaturedForYou.kt`**: Dynamic "Featured for you" album selection from listening language/region/activity.
- **`SearchScreen.kt`**: Search UI, suggestions, direct YT/YTM link paste, filtered results, category/browse entry points (Browse genres, Moods & moments, Genres).
- **`MoodGenreScreen.kt`, `GenreDiscovery.kt`, `BrowseControls.kt`**: Browse category screens sharing `CategoryTopBar` and `CategoryHeroCard`, full-shelf queueing on tap, deduplicated lazy keys, Recently Played filtering of synthetic `mood:`/`genre:` entries.
- **`ArtistScreen.kt`**: Artist hero, latest/popular releases, featuring, radio, related artists; `Song.artistCredits` renders individually clickable artist links.

> The legacy `UnifiedSearchEngine` / `SearchIndex` / `SearchFusionRanker` / `SearchRankingPolicy` stack and related graph/ranking helpers were deleted in the v2.0.0 cleanup. Do not reintroduce them.

---

## 6. Autoplay & Recommendation Engine (`recommendation/`)

- **`engine/RecommendationEngine.kt`, `engine/AutoplayRefillCoordinator.kt`, `engine/RunwayController.kt`, `engine/RecommendationDiagnostics.kt`**: Background runway maintenance targeting a steady upcoming queue, multi-anchor continuation, widened retries and read-only telemetry.
- **`candidates/`**: `RollingCandidatePool` (overflow survivor cache), `CandidatePoolBuilder`, `DefaultCandidateSources`, `LibraryIndex`, `InstantTrackCatalog`, `RecommendationCandidateSource`.
- **`identity/`**: `OfficialSourceRegistry`, `ReleaseAudioClassifier` (Tier A/B trust, verified studio audio), `RecordingIdentityResolver` (composition families and recording dedupe), `GenuineMusicPredicate`.
- **`filtering/`**: `EligibilityPolicy`, `DuplicateFilter`, `SessionConsistency`, `SessionTheme`; model-level session locks in `model/SessionContract.kt`.
- **`ranking/`**: `CandidateRanker`, `ModeRankerConfig`, `SceneRanker`; sequencing in `sequencing/` (`SequenceOptimizer`, `TransitionScorer`, `SequenceConfig`).
- **`vibe/`**: `SessionVibe` (language/genre/mood/era/deity session identity), `ArtistLanguageMap`.
- **`profile/`**: `UserProfileRepository`, `UserTasteSnapshot`, `TasteProfileBuilder`.
- **`modes/`**: `ArtistStationPolicy`, `RadioSessionManager`; **`graph/`**: `CoPlayGraph`, `MultiSeedRadio` (radio seed tokens and multi-seed merge).
- **`home/`**: `HomeRecommendationComposer`, `TrendingFeedPolicy`.
- **`events/`**: `EventRecorder`, `RecommendationEventRepository`, `AndroidSqliteEventBackend`.
- **`features/` & `model/`**: metadata enrichment/extraction, genre ontology, track features, request/result models.

`PlayerConnection` (`ui/`) holds the direct `/next` endless runway path alongside the refill coordinator; explicit user queue and manual actions always take priority. Mix Studio is not implemented.

---

## 7. UI Layer (`ui/`)

- **`MainActivity.kt`, `Nav.kt`, `VelvetApp.kt`**: Single-activity Compose app, navigation routes, lazy app singletons.
- **`PlayerConnection.kt`**: UI-side playback bridge between Compose state and `PlaybackService`/`QueueManager`; queue/radio/autoplay orchestration; `handleRefillDecision` / legacy refill helper removed in cleanup.
- **`NowPlaying.kt`, `Controls.kt`, `PlayerUiSync.kt`, `QueueSheet.kt`, `QueueScrollPolicy.kt`, `QueueGesturePolicy.kt`, `QueueSwipePolicy.kt`**: Now Playing (proportional artwork, flowing live lyric, wide seekbar, transport dock), 3-stop queue sheet, drag reorder, swipe actions.
- **`HomeScreen.kt`, `SearchScreen.kt`, `MoodGenreScreen.kt`, `GenreDiscovery.kt`, `ArtistScreen.kt`, `CollectionScreens.kt`, `LibraryScreen.kt`, `ImportScreen.kt`**: Discovery, collections, library and playlist import flows.
- **`SettingsScreen.kt`, `SettingsControls.kt`, `SettingsToggleColors.kt`, `EqualizerScreen.kt`, `DeveloperScreen.kt`, `QueueHealthScreen.kt`, `BackupUi.kt`, `OnboardingSurveyScreen.kt`, `RadioNotificationBanner.kt`**: Settings, audio effects, diagnostics, backup and onboarding.
- **`Theme.kt`, `AccentMath.kt`, `Components.kt`, `OriginMotion.kt`, `FrozenOnExit.kt`, `VersionTapCounter.kt`**: Theme system, shared components, motion and developer version-tap unlock.

---

## 8. Diagnostics (`diagnostics/`)

- **`DiagnosticsLogger.kt`, `CrashHandler.kt`, `LastErrorTracker.kt`**: Rolling redacted logs, crash capture, last playback error.
- **`QueueHealthMonitor.kt`, `AutoplaySoakTester.kt`, `DiagnosticRunner.kt`, `DiagnosticsModel.kt`, `DiagnosticsVerdictMapper.kt`**: queue health metrics, 60-track autoplay soak test, diagnostic snapshot runner.

---

## 9. Build & Test Notes

- Unit tests: `gradle :app:testDebugUnitTest` (AGP 9.5.3; do not use `testReleaseUnitTest`). Last verified baseline: 92 files, 575 tests, 0 failures/errors/skips.
- Release build: `gradle :app:assembleRelease` in a separate invocation to avoid R8 memory pressure. Release signing requires `keystore/velvet.jks` + `keystore.properties` or `VELVET_KEYSTORE*` env vars; otherwise the build fails deliberately.
- CI workflow (`.github/workflows/build.yml`) uses JDK 17 and Gradle 9.9.4.
- Historical logs: `docs/archive/PROGRESS.md`, `docs/archive/RECOMMENDATION_ENGINE_PROGRESS.md`.
