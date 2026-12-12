# VELVET Architecture Guide

A complete technical map of **VELVET** for Android: architecture, audio pipeline, UI layer, caching, and offline support.

Kotlin package root: `com.velvet.app` (`app/src/main/java/com/velvet/app/`).

---

## 1. Architecture Overview

VELVET is a modern, single-activity Android application built with Kotlin, Jetpack Compose, and Material 3 Expressive theming. It interfaces with YouTube Music to provide pure music streams without ads, trackers, or account dependencies.

| Component | Technology |
|---|---|
| minSdk / targetSdk / compileSdk | 31 / 36 / 36 |
| Language & Runtime | Kotlin 2.1.0, Coroutines, Flow |
| UI Framework | Jetpack Compose (BOM 2024.12.01), Material 3 Expressive |
| Media Engine | AndroidX Media3 1.5.1 (ExoPlayer, MediaSession, CacheDataSource) |
| Audio Extraction | NewPipeExtractor (v0.27.1) & native YT Music InnerTube |
| Image Loading | Coil 2.7 |
| Networking | OkHttp 4.12 |
| Persistence | kotlinx.serialization (Encrypted/Local JSON store in internal storage) |
| License | GPL-3.0 |

---

## 2. Key Modules & Subsystems

### UI Layer (`com.velvet.app.ui`)
- **`Theme.kt`**: Material 3 Expressive theming engine featuring 100% solid, opaque surfaces, deep AMOLED black mode, clean light mode, and signature VELVET accents (Velvet Purple, Emerald, Cyan, Rose, Amber, Blue).
- **`HomeScreen.kt`**: Main discovery hub with Quick Shortcuts, Now Playing spotlight, pure music trending, artist mixes, and a 3x3 matrix Speed Dial grid for rapid one-tap playback.
- **`NowPlaying.kt`**: Full-screen player with high-resolution artwork, time-synced lyrics with LRCLIB, 5-band equalizer shortcut, sleep timer, and swipe gestures.
- **`Components.kt`**: Shared design elements including solid `ModalBottomSheet` containers, pure music filtering badges, and adaptive artwork loaders.
- **`CollectionScreens.kt` & `LibraryScreen.kt`**: Local playlist editor with real-time undo toast, multi-mode sorting (A-Z, artist, duration), liked songs hub, and downloads manager.
- **`SettingsScreen.kt`**: Preferences for typography (System, Inter, Outfit, Space Grotesk, Source Serif), accent colors, streaming cache size, auto lyrics, and update checker.

### Audio & Playback Engine (`com.velvet.app.playback`)
- **`PlaybackService.kt`**: Foreground `MediaSessionService` coordinating ExoPlayer, audio focus, lock-screen controls, system media notifications, and crash-safe state persistence across stop/task-removal lifecycle events. Track transitions are direct and gapless-friendly via 3-track ahead-of-time stream prefetching (`StreamResolver.prefetchUpcoming` for `N+1..N+3`); crossfade automix remains removed (single ExoPlayer instance).
- **`PlayerQueueManager.kt`**: Logical single source of truth for the active track, explicit `userQueue`, upcoming tracks, history, repeat/shuffle modes, and session-scoped `removedSongIds`/`removedGroupIds`/`removedRecordingIds` (`QueueState.isRemoved`) synced with `DismissedTrackRegistry` so removed tracks never reappear across shuffle rebuilds, `Repeat.ALL`, autoplay appends, or app restarts.
- **`PlaybackStateManager.kt`**: Atomic temp-file + `fsync` + atomic rename checkpoint store (`persisted_playback_state.json`) saving queue/radio context and removed-track sets across 300ms debounced edits, pause/seek/stop transitions, and 15s periodic ticks during playback (`PlaybackCheckpointScheduler`).
- **`AudioFx.kt`**: Audio processing engine providing 5-band graphic equalizer, Bass Boost, Virtualizer (3D audio stage), and LoudnessEnhancer.
- **`SleepTimer.kt`**: Audio countdown timer with graceful volume fade-out.
- **`PlaybackTrackNormalizers.kt`**: Thread-safe `SessionHistory` ring buffer and diacritic/Hindi-Latin title & artist normalizers shared by dismissal tracking and recommendation identity.

### Endless Runway & Recommendation Engine (`com.velvet.app.recommendation` & `com.velvet.app.diagnostics`)
- **`RunwayController.kt` & `AutoplayRefillCoordinator.kt`**: Spotify-style off-main background Runway queue maintainer targeting `30` upcoming tracks (`REFILL_BELOW = 15`, `URGENT_BELOW = 6`, `MIN..MAX_BATCH = 15..20`), 8 trigger sources (playback start, track transition, queue edit, user-queue consume, Next coalescing via `NextTapCoalescer(150ms)`, prefetch watermark, connectivity recovery, autoplay toggle), `try/finally` (`NonCancellable`) + 8s watchdog invariant, commit-time identity revalidation, `ExoSyncSerializer`, session-only stepped anchors (`historySongs.takeLast(10)` + `radioSeedSong`), and immediate widened second-pass retry (`widenEra` + `widenMood` + multi-anchor continuation fetch) when two consecutive refills return `< MIN_BATCH` (`15`).
- **`RollingCandidatePool.kt` & `DefaultRecommendationEngine`**: Holds up to `200` pre-verified overflow tracks pre-drained in RAM before network calls, expands multi-seed `/next` continuation pages (`buildChainedSeeds`) with an ordered 4-step gate degradation ladder (`allowNearDuplicateUnplayedUploads` -> `widenEra` -> `widenMood` targeting `TARGET_VERIFIED_SURVIVORS = 40`), enforces `SessionVibe`, last-50-session, and 14-day early-skip guards uniformly on `g6_library`/`g0_instant_catalog`, and strictly caps library rediscovery at `<= 25%` (`minOf(baseMaxLibrary, totalDiscoveryAvailable / 3)`).
- **`SessionVibe.kt` & `ArtistLanguageMap.kt`**: Locks active session language (`hi`/`en`/`pa`/`ta`/`te`/etc.), genre, mood, and era using learned on-device artist language maps (`<= 500` artists persisted cleanly) plus optional `"Allow mixed languages in Autoplay"` override (`SettingsScreen`).
- **`CandidateRanker.kt`, `DefaultSequenceOptimizer`, `TasteProfileBuilder.kt` & `ArtistStationPolicy.kt`**: Multi-horizon taste + 30+ day unplayed freshness boosts, 1-in-5 vibe-locked discovery novelty slots, deterministic `randomSeed` exploration, session early-skip artist/genre learning, and strict `ARTIST_RADIO` purity (`>= 60%` selected artist without anchor drift, `~25%` collaborators, `~15%` same-era/same-genre neighbours, `0` unrelated artists, scaling down cleanly when artist catalogs are short).
- **`QueueHealthMonitor.kt`, `AutoplaySoakTester.kt`, `DiagnosticsLogger.kt`, `DeveloperScreen.kt` & `QueueHealthScreen.kt`**: Rolling 256 KB redacted diagnostics ring buffer, global crash capture (`filesDir/crash/`), `30`-refill per-generator `RefillFunnelRecord` ring + copy export, `N+1..N+3` stream prefetch state display, separate `REFILL_STALL` vs `STREAM_RESOLVE_STALL` tracking, and a 60-advance Developer Options **Autoplay Soak Test** runner (real engine & network, no audio).

### Data & Extraction Layer (`com.velvet.app.data`)
- **`YouTubeMusicInnertube.kt` & `StreamResolver.kt`**: Resolves direct Opus/AAC streams, prepends newly fetched YT Music `/next` continuation pages (`playlistPanelContinuation`) ahead of cached `page1`, pre-fetches stream URLs for the next 3 upcoming tracks (`UPCOMING_PREFETCH_COUNT = 3`), and distinguishes cache-hit transitions from cold `StreamResolveStall` latency.
- **`LibraryIndex.kt` & `InstantTrackCatalog.kt`**: Off-main indexed library & studio catalog similarity lookup with local taste/freshness/skip awareness for sub-millisecond urgent fallback.
- **`Models.kt`**: Domain models including `Song`, `Playlist`, and `isPureMusic()` heuristic filter that blocks movie trailers, podcast interviews, and meme clips from playback.
- **`Downloads.kt`**: Offline media manager with background download worker and track persistence.
- **`Lyrics.kt`**: Synchronized and plain lyrics fetcher integrating LRCLIB API.

---

## 3. Session-Context-Aware Autoplay Addon (local branch `session-context`)

Built as five local phases `S1`–`S5` on top of the accepted queue fix (`099a8df`). No SDK, dependency, build-file, remote or Mix Studio change was made.

- **`SessionVibe.kt`**: Adds confidence-bearing `SessionIdentity` (category, subcategory, format, era, mood, tempo, deity) derived from recent/completed seeds with skip decay. Category confidence must reach `0.60` and deity confidence `0.70` before the identity is treated as locked; low-confidence sessions retain the old language/genre behaviour.
- **`TrackFeatureRecord.kt`, `GenreOntology.kt`, `MetadataFeatureExtractor.kt`**: Add defaulted `devotionalFormatIds` / `deityIds` evidence maps and controlled Bhajan/Aarti/Mantra/Chalisa/Kirtan/Stotra plus deity aliases. Title, album, description and artist signals are independent and capped; weak evidence stays unverified and no deity or subgenre is invented. Old stored JSON records load without migration.
- **`ModeRankerConfig.kt` & `CandidateRanker.kt`**: Add category-specific session-first weight profiles and T1/T2/T3/OUTSIDE tiers. A confident session lowers long-term taste/artist affinity, penalises outside identity, and never relaxes a verified session deity during widening. Artist Radio keeps its artist-intent weights.
- **`RecommendationDiagnostics.kt`, `RecommendationEngine.kt`, `AutoplayRefillCoordinator.kt`, `QueueHealthMonitor.kt`, `AutoplaySoakTester.kt`**: Carry session category, confidence, accepted tier counts and `outside_session_identity` candidates into Queue Health and the soak report. These fields are read-only telemetry and never change a gate outcome.
- **Held invariants:** verified original studio audio only, no remixes/covers/videos, recording-level composition dedupe, queue/session-history/dismissed dedupe, artist spacing, single ExoPlayer, `QueueManager` as playback-state owner, and no Mix Studio work.
- **`RecordingIdentityResolver.kt` (composition families):** well-known devotional works such as Hanuman Chalisa/Aarti/Ashtak, Bajrang Baan, Shiv Chalisa/Stotram, Gayatri Mantra and Om Jai Jagdish Hare share one evidence-only family key across creators, scripts and spelling/tag variants, including suffixed uploads such as `Hanuman Chalisa Superfast`. All existing dedupe hooks inherit it, so the seed owns the only slot for that work; other works of the same deity and feel fill the rest of the queue. Explicit user replay still bypasses the family block.
- **`SessionContract.kt`, `SessionConsistency.kt` & `QueueConsistencyGate.kt`:** a frozen, serialisable session identity locks evidence-backed language/category/devotional format/deity/composition at session start. Every generated queue-entry path (restore, `appendAutoplay`, prepared fast path, Smart Shuffle, refill commit) rechecks that contract plus a rolling 25-song devotional-family/recording/original-audio gate. Manual user adds and explicit replay are untouched; stale Radio and Autoplay checkpoints are sanitised on restore while manual playlist songs survive.
- **`PlayerConnection.kt`, `AutoplayRefillCoordinator.kt`, `PlaybackStateManager.kt` & `PlaybackService.kt`:** freeze and persist the contract, use it instead of live language settings for seed prep and refill snapshots, and hard-gate candidate language/category/deity in the coordinator. `QueueManager` remains the sole playback-state owner and ExoPlayer remains a view.
- **`OfficialSourceRegistry.kt` & `ReleaseAudioClassifier.kt` (source trust tiers):** one editable registry of fixture-confirmed official labels marks Tier A; Topic/ATV, distributor auto-generated releases and YTM catalog uploads are also Tier A. Tier A loosely accepts benign `film`/`part N`/`version`/`dialogue` words and allows 20-minute uploads (30 minutes for evidence-backed devotional), while Tier B keeps the strict 13-minute original-audio rule. Video/lyric/live/cover/remix/Lo-fi/karaoke/mashup/instrumental/trailer/scene/interview/podcast stay rejected for both tiers, and a label badge alone still never means verified studio audio.
- **Verification:** `gradle testReleaseUnitTest` → current baseline in the latest test report, 0 failures/errors/skips; five real YTM `/next` fixtures plus focused identity/evidence/ranking/diagnostics/composition-family/session-contract/source-trust suites are green. Actual 30-song feel and 120Hz smoothness remain phone-only checks; see `RECOMMENDATION_ENGINE_PROGRESS.md` §§6–9 for numbers and the owner checklist.
### Unified Search Rebuild (`session-context`)
- **`UnifiedSearchModels.kt`, `SearchIndex.kt` & `UnifiedSearchEngine.kt` (unified Search):** Search is a live, discovery-first surface built from YouTube Music plus a relaxed NewPipe fallback. `SearchIndex` normalises case/punctuation/diacritics/Indic aliases and scores token/phrase matches; variants and third-party uploads are demoted, never rejected. `UnifiedSearchEngine` assembles dynamic sections (Top result, Songs, Related songs, Playlists, Albums, Artists, More from YouTube), runs a song-centric second pass for real collections and artists, supports YTM continuation paging, and keeps Tier A/OFFICIAL rows in primary sections while Tier 2/`THIRD_PARTY` rows stay discoverable under "More from YouTube". Autoplay/Radio/Home filters are untouched.
- **`YouTubeMusicSearchResults.kt` & relaxed YTM parsing:** `searchAllLoose`, `searchAllLooseContinuation` and `fetchRelatedLoose` parse unfiltered YTM search/related pages (songs, artists, albums, playlists, continuation token). Defaulted `relaxed` flags with `@JvmOverloads` keep every legacy strict caller and parser test unchanged.
- **`SearchScreen.kt` (unified results UI):** the All tab uses `UnifiedResults` with dynamic sections and no fixed caps; `SearchViewModel` keeps its public API, filter chips and focus/IME contracts. Tabbed filters keep the legacy pager path. A "YouTube" source hint marks Tier 2 rows.
### Display Language vs Content Language
- **`AppDisplayLocale.kt`:** system-locale-only source (`hl`, `gl`, NewPipe localization/content country) for interface/display metadata. `SearchLanguageState` remains a CONTENT preference for music discovery/filtering; it never changes the language of the app or its metadata. `VelvetApp`, `YouTube.Search`, suggestions, fallback Innertube searches, genre tiles and `UnifiedSearchEngine` use this display locale.
- **Language-independent artist parsing & clickable subtitles:** `YouTubeMusicInnertube` now resolves the artist from its `UC...` channel link/navigation boundary instead of an English-only label list, so localised labels such as `????` cannot replace the artist name. `SongRow` exposes `onArtistClick`, wired from search rows and top results to `Route.Artist`; Now Playing uses the same `song.artistUrl`.
- **Filter reset:** `SearchViewModel` resets the filter to `All` on clear and on every new search; re-submits caused by filter selection or content-language changes preserve the selected filter.
### Artist Page and Artist Credits
- **`ArtistScreen.kt`:** reference-style artist page with hero, latest-track promo, numbered Popular list (See all/See less), Artist Pick, Popular releases, Featuring, RADIO, and Fans also like as the final section. Empty sections are hidden. `YouTube.ArtistPage.related` fetches real related channels from the channel `CHANNELS` tab.
- **Per-artist links:** `Song.artistCredits` plus `ArtistCreditsText` make every credited artist individually clickable in song rows, Now Playing and the queue. Search-result rows deliberately disable artist-subtitle clicks to prevent accidental artist navigation.
### Search Playback Shuffle
- Search-result taps now use `searchShuffledPlaylist()`: the tapped song stays first, the rest are reshuffled three times, and playback starts with `shuffled = true`. Attribution is unchanged and QueueManager remains the sole queue owner.
