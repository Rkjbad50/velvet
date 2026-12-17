# VELVET Offline Development Progress

## Completed: Swipe Artwork Blink Fix, Camera Background Stutter Fix & Apple iOS 18 Liquid Glass UI (Build 9044)

### Backup Snapshot
- Created pre-edit local backup at `_local_backups/before_blink_and_camera_fix_20261217_1321/` with `RESTORE_NOTE.txt` covering all modified files.

### Task A — Now Playing & MiniPlayer Swipe Artwork Blink Fix
- **Root Causes Found**:
  1. `NowPlaying.kt` snapped `artDragAnim` / `miniDragAnim` back to `0f` immediately after `PlayerConnection.next()` / `previous()`, before `NextTapCoalescer` (150ms) emitted the new `PlayerConnection.current` song, causing a 1-frame flash of the previous artwork.
  2. `Artwork(...)` in `Components.kt` had `crossfade(true)` enabled and no per-track `memoryCacheKey` / `key(song.id)` isolation, and adjacent tracks were not preloaded.
- **Files Modified**: `app/src/main/java/com/velvet/app/ui/Components.kt`, `app/src/main/java/com/velvet/app/ui/NowPlaying.kt`
- **Fixes Applied**:
  - Added `crossfade: Boolean = true` and `memoryCacheKey: String? = null` (`placeholderMemoryCacheKey` locked to the same track only) to `Artwork(...)`.
  - Added `pendingArtTargetId` / `pendingMiniTargetId` handoff guards so settled swipe cards stay locked in place until `PlayerConnection.current` emits the target song.
  - Wrapped carousel & MiniPlayer cards in `key(...)` with `crossfade = false` and preloaded `prevSong` + `nextSong` thumbnails into Coil memory cache.

### Task B — Background Audio Stutter & Camera RAM Pressure Fix
- **Root Causes Found**:
  1. `PlaybackService.kt` used `DefaultLoadControl` with tight 15s min / 500ms playback buffers and `C.WAKE_MODE_LOCAL`.
  2. `VelvetApp.kt` had no `onTrimMemory(level)` handler to release Coil's ~25% RAM image cache during Camera launch spikes.
- **Files Modified**: `app/src/main/java/com/velvet/app/playback/PlaybackService.kt`, `app/src/main/java/com/velvet/app/data/StreamResolver.kt`, `app/src/main/java/com/velvet/app/VelvetApp.kt`
- **Fixes Applied**:
  - Upgraded `DefaultLoadControl` to `30_000ms` min / `90_000ms` max / `2_500ms` playback / `5_000ms` rebuffer (`8 MB` target buffer) + `C.WAKE_MODE_NETWORK`.
  - Added `onTrimMemory(level)` in `VelvetApp.kt` to clear Coil's memory cache on memory pressure without touching active ExoPlayer buffers.
  - Added lightweight `[PERF-DEBUG]` logs for audio-only stream selection, ExoPlayer rebuffer duration, and `onTrimMemory`.
  - Confirmed `rememberPosition` in `NowPlaying.kt` already pauses polling via `repeatOnLifecycle(Lifecycle.State.STARTED)` and `AndroidManifest.xml` already declares `foregroundServiceType="mediaPlayback"` + `WAKE_LOCK`.

### iOS 18 Liquid Glass UI + Settings Toggle
- **Files Modified**: `app/src/main/java/com/velvet/app/data/Library.kt`, `app/src/main/java/com/velvet/app/data/Backup.kt`, `app/src/main/java/com/velvet/app/ui/Theme.kt`, `app/src/main/java/com/velvet/app/ui/MainActivity.kt`, `app/src/main/java/com/velvet/app/ui/NowPlaying.kt`, `app/src/main/java/com/velvet/app/ui/SettingsScreen.kt`
- **Changes**: Added `LibraryData.liquidGlassEnabled` (default `true`) + `"Liquid Glass UI"` toggle in **Settings -> Appearance & Theme**, iOS 18 translucent frosted dark/light palettes, directional specular rim + top sheen (`liquidGlassSurface` / `GlassSurface`), floating iOS 18 capsule `BottomTabs`, and Liquid Glass `MiniPlayer` / `SettingsScreen` cards.

### User Test Guide
1. Open **Now Playing**, swipe left/right 5 times rapidly -> incoming artwork should glide in continuously with **zero flash** of the previous cover.
2. Swipe left/right on the **MiniPlayer** -> track artwork/title should slide smoothly in sync.
3. Play a song in the background, open **Camera**, take 3–4 photos -> audio should play smoothly without stutter.
4. Open **Settings -> Appearance & Theme** -> toggle **Liquid Glass UI** ON/OFF and switch **Dark theme** ON/OFF to preview both iOS 18 Liquid Glass and classic modes.

---

## Completed: Queue Gesture Lock, Developer Options Cleanup & Settings Verification (Build 9024)

### Backup Snapshot
- Created pre-edit local backup at `_local_backups/before_part_queue_settings_20261211_2151/` with `RESTORE_NOTE.txt` covering all modified files.

### 1. Velocity-Independent Single-Step Queue Gesture & Track Scroll Lock
- **Files**: `app/src/main/java/com/velvet/app/ui/QueueScrollPolicy.kt`, `app/src/main/java/com/velvet/app/ui/QueueSheet.kt`
- **Changes**:
  - Updated `QueueScrollPolicy.resolveThreeStopAnchor` so gentle normal drags (`>= 24dp` or `>= 12%` of stage gap, at zero velocity) trigger clean single-step transitions (`Hidden <-> Peek <-> Expanded`), and `Expanded` (`STATE_FULL`) **never** skips `Peek` (`STATE_HALF`) to `Hidden` regardless of swipe speed.
  - Added pure touch-session arbitration helpers (`onPreScrollSession`, `onPostScrollSession`, `onPreFlingSession`, `onPostFlingSession`) enforcing a 1-touch-session = 1-action lock captured at pointer-down (`startAnchor`, `startListAtTop`) and held until finger lift and fling end:
    - **Rule 1 (`STATE_HALF` upward)**: Consumes 100% of upward drag and fling velocity even after hitting `STATE_FULL`, keeping the inner track list at 0px until a second touch starts in `STATE_FULL`.
    - **Rule 2 (`STATE_FULL` scrolled mid-list downward)**: Scrolls inner list back to Track #1 and absorbs/discards 100% of excess downward drag/fling momentum so the sheet stays pinned at `STATE_FULL` until the next touch.
    - **Rule 3 (`STATE_FULL` at Track #1 downward)**: Enforces a hard floor clamp at `STATE_HALF` (`peekHeightPx`) across both list nested scroll and header drag so a single gesture never passes `STATE_HALF` or dismisses.
    - **Rule 4 (`STATE_HALF` at Track #1 downward)**: Collapses and snaps cleanly to `STATE_CLOSED` on normal `>= 24dp` drag or swipe.
  - Left visual UI, colors, header, album art dimming, player bar, backdrop tap dismiss, horizontal row swipes, and `≡` drag-to-reorder untouched.

### 2. Developer Options Cleanup
- **File**: `app/src/main/java/com/velvet/app/ui/DeveloperScreen.kt`, `app/src/main/java/com/velvet/app/ui/SettingsScreen.kt`
- **Changes**:
  - Removed internal engineering-only panels/items irrelevant to users (`A0 Queue Health` card, `A0.5 Autoplay Soak Test`, `A6/A7` recommendation engine/refill inspectors, `Switch Preferred Client`, `Skip near-duplicates in shuffle` dev switch, `Ring-Buffer Log Viewer`, GitHub update check in Dev screen, and internal dependency/build rows like Kotlin/Compose/OkHttp/Git Commit/Build Time/SDK targets).
  - Kept clean user-practical tools: **Last Crash (Uncaught)**, **App & Device Info**, **Last Playback Error**, **Playback Diagnostics** (`Run Diagnostics` + verdict), and **Recovery & Support** (`Clear Stream Cache`, `Re-resolve Current Song & Retry`, `Reset Audio Engine`, `Copy Report`, `Export Report`).

### 3. Settings Audit, Removal of "Queue drag handles" & Fixes
- **Files**: `app/src/main/java/com/velvet/app/ui/SettingsScreen.kt`, `app/src/main/java/com/velvet/app/ui/QueueSheet.kt`, `app/src/main/java/com/velvet/app/VelvetApp.kt`, `app/src/main/java/com/velvet/app/ui/PlayerConnection.kt`, `app/src/main/java/com/velvet/app/playback/PlayerQueueManager.kt`, `app/src/main/java/com/velvet/app/data/Backup.kt`
- **Changes**:
  - Removed `"Queue drag handles"` toggle from Settings and kept drag reorder permanently enabled when unlocked (`!isQueueLocked` in `QueueSheet.kt`), while keeping `LibraryData.queueDragReorderEnabled` for backward backup compatibility.
  - Fixed **Autoplay** toggle OFF so it syncs `queueManager.setAutoplay(false)` and immediately clears pre-populated unplayed `AUTO_SUGGESTED` items when not in an active Radio session (`PlayerConnection.onAutoplayToggledOff`).
  - Fixed **Back up automatically** (`Backup.kt` digest) to include Settings preferences so setting changes also trigger automatic backup snapshots.
  - Verified all remaining Settings options end-to-end (Dark theme, 10 Accent colors, 7 Font styles, 3 Seekbar styles, Pulse wave + 4 Visualizer styles, Listening languages, Chart region, Autoplay, Mix languages, Self-healing, Hi-Res audio, Auto lyrics, Equalizer & ULT Bass, Export/Restore/Import, Downloads/Clear history/Clear search/Reset profile, About/Update checks/7-tap Developer unlock).

### Verification Summary
- `:app:testDebugUnitTest`: **522 passed, 0 failed, 0 skipped** (82 suites)
- `:app:testReleaseUnitTest`: **522 passed, 0 failed, 0 skipped** (82 suites)
- `:app:lintDebug`: **0 errors**, 49 warnings
- Test APKs built & verified (`com.velvet.app.test`, `versionCode=9024`):
  - `D:\CLAUDE\CLAUDE CODE\VELVET_APK\velvet-test-9024-debug.apk`
  - `D:\CLAUDE\CLAUDE CODE\VELVET_APK\velvet-test-9024-release.apk`


---

## Completed: Search Results Scroll & Pagination Crash Fix (Build 9025)

### Backup Snapshot
- Created pre-edit snapshot at `_local_backups/before_search_pagination_crash_20261212_1048/` with `RESTORE_NOTE.txt`.

### Root Causes Fixed
1. **Duplicate / Non-Unique List Keys**: Added strictly unique composite keys (`"${sectionKey}_${entity.key}_$idx"`, `"${sectionKey}_card_${entity.key}_$idx"`, `"${sectionKey}_artist_${entity.key}_$idx"`) across every section in `UnifiedResults` (`SearchScreen.kt`) and deduplicated by both `entity.key` and `song.id` in `SearchOrderingPolicy.dedupByIdStable`.
2. **Mid-Scroll Re-Mutation Above Viewport & Overlapping Pagination**: Updated `SearchViewModel.loadMoreUnified()` and `SearchOrderingPolicy.appendUnifiedContinuationPage()` to deduplicate incoming Page 2+ items against all already-loaded entities/videoIds and append newly fetched songs strictly to the end of **More from YouTube** without touching or re-sorting any section above the scroll position; added `isLoadingMoreSearch` lock and fixed `UnifiedResults` bottom-scroll check (`last >= totalItems - 4`).
3. **Null-Safe & Malformed Item Guards**: Added `runCatching` fallbacks in `SearchRankingPolicy`, `SearchIndex`, and `UnifiedSearchEngine` to handle `-1L` duration (live/shorts), blank/missing artist/id, and emoji-only strings safely without crashing.
4. **Immutable UI Snapshots**: Emitted `.toList()` immutable copies in `SearchOrderingPolicy`, `UnifiedSearchEngine`, and `SearchViewModel`.

### Verification
- `:app:testDebugUnitTest`: **525 passed, 0 failed, 0 skipped** (including `SearchPaginationCrashFixTest`)
- `:app:testReleaseUnitTest`: **525 passed, 0 failed, 0 skipped**
- `:app:lintDebug`: **0 errors**


---

## Completed: Queue Swipe Corner Micro-Smoothing (Build 9026)

- **Backup**: `_local_backups/before_queue_swipe_corners_20261212_1105/`
- **Change (`QueueSheet.kt`)**: Replaced `RoundedCornerShape(16.dp)` on `SwipeableQueueRow` outer swipe underlay and sliding foreground row with a shared `remember { RoundedCornerShape(6.dp) }`, matching the `6.dp` album art corners for subtle micro-smoothened edges during left/right swipe.


---

## Completed: Settings Layout Improvement (Build 9027)

- **Backup**: `_local_backups/before_settings_move_playback_20261212_1122/`
- **Change (`SettingsScreen.kt`)**: Moved **Listening languages** and **Chart region** from **Appearance & Theme** into the **Playback** section above **Autoplay**.


---

## Completed: Popularity-Aware Search Ranking, Same-Composition Blocker & Dynamic Radio Variety (Build 9028)

### Backup Snapshot
- Created pre-edit snapshot at `_local_backups/before_algo_search_upgrade_20261212_1226/` with `RESTORE_NOTE.txt`.

### Changes
1. **Popularity-Aware Search Ranking & Fake Artist Filtering (`YouTubeMusicInnertube.kt`, `SearchIndex.kt`, `SearchRankingPolicy.kt`, `UnifiedSearchEngine.kt`)**:
   - Added `parsePlayCountText()` in `YouTubeMusicInnertube` to extract `"7.4B plays"`, `"465M plays"`, `"120K views"` into `Song.viewCount`.
   - Added `SearchIndex.normalizeQueryCore()` stripping leading honorifics (`shree`, `shri`, `sri`, `om`, `jai`, `the`, `a`, `an`) for query-relevance matching so `"Shree Hanuman Chalisa"` matches `"hanuman chalisa"` equally without penalty.
   - Upgraded `SearchRankingPolicy.songQualityScore()` to a `0..+45` logarithmic `viewCount` boost + `+15` official/Topic boost, and raised the non-mix duration window so 9–12 min devotional/classical tracks are not penalized as `LONG_MIX`.
   - Added `SearchIndex.isLikelyFakeArtistChannel()` to exclude song-title / junk lyric-status channels from the **Artists** carousel.
2. **Same-Composition Cover Blocker (`RecordingIdentityResolver.kt`)**:
   - Added `extractCompositionKey(song)` stripping brackets, variant tags (`superfast`, `lofi`, `slowed`, `reverb`, `remix`, `cover`, `live`, `unplugged`, `108 times`, `full`, `female`, `male`, `part 1/2`), and honorifics, plus `> 0.75` token-similarity matching in `isSameCompositionTitle()`.
3. **Dynamic Radio Variety (`RecommendationRequest.kt`, `RecommendationEngine.kt`, `CandidateRanker.kt`, `SequenceOptimizer.kt`)**:
   - Added `recentSurfacedKeys` 60-item rolling ring-buffer in `DefaultRecommendationEngine` with `-0.25 * penaltyScale` freshness penalty in `DefaultCandidateRanker`.
   - Added weighted probabilistic sampling (`max(1, score)^2`) with session jitter (`-0.06..+0.06`) over the top-25 mood-matched candidates in `DefaultSequenceOptimizer` (preserving the top `#1` pick, mood/language constraints, and anti-artist-spam rules).

### Verification
- `:app:testDebugUnitTest`: **528 passed, 0 failed, 0 skipped** (84 suites, including `SearchAndAutoplayVarietyUpgradeTest`)
- `:app:testReleaseUnitTest`: **528 passed, 0 failed, 0 skipped** (84 suites)
- `:app:lintDebug`: **0 errors**
