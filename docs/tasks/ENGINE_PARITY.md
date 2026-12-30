# VELVET Engine Parity Checklist

Inventory created in **Phase 0** of `VELVET_ENGINE_REBUILD_2026-12-30_1945_IST.md`.
Tracks every public function/state on `PlayerConnection`, every `PlaybackService` responsibility,
and every feature that must remain working when switching to `com.velvet.app.engine` (Phases 1–5).

---

## 1. UI Files Calling `PlayerConnection`
- `ui/ArtistScreen.kt`
- `ui/CollectionScreens.kt`
- `ui/Components.kt`
- `ui/DeveloperScreen.kt`
- `ui/EqualizerScreen.kt`
- `ui/GenreDiscovery.kt`
- `ui/HomeScreen.kt`
- `ui/HomeShelvesUi.kt`
- `ui/LibraryScreen.kt`
- `ui/MainActivity.kt`
- `ui/MoodGenreScreen.kt`
- `ui/NowPlaying.kt`
- `ui/QueueSheet.kt`
- `ui/SearchScreen.kt`
- `ui/SettingsScreen.kt`
- `ui/SwipeableTrack.kt`

---

## 2. `PlayerConnection` Observable State (`ui/PlayerConnection.kt`)
- [ ] `current: Song?`
- [ ] `isPlaying: Boolean`
- [ ] `playWhenReady: Boolean`
- [ ] `isBuffering: Boolean`
- [ ] `repeatMode: Int`
- [ ] `durationMs: Long`
- [ ] `savedInitialPositionMs: Long`
- [ ] `error: String?`
- [ ] `brokenStreamingBanner: String?`
- [ ] `currentPlaylistId: String?`
- [ ] `currentPlaybackContext: PlaybackContext?`
- [ ] `isRadioActive: Boolean`
- [ ] `isArtistRadioActive: Boolean`
- [ ] `radioSeedSong: Song?`
- [ ] `activeRadioSessionId: String?`
- [ ] `activeSessionContract: SessionContract?`
- [ ] `radioBannerState: RadioBannerState?`
- [ ] `queueState: QueueState` (`userQueue`, `upNext`, `history`)
- [ ] `isQueueLocked: Boolean`
- [ ] `shuffle: Boolean`
- [ ] `shuffleMode: ShuffleMode`
- [ ] `queue: List<QueueItem>`
- [ ] `upcomingNextSong: Song?`
- [ ] `previousTrackSong: Song?`
- [ ] `isUserPlaylistActive: Boolean`

---

## 3. `PlayerConnection` Functions (`ui/PlayerConnection.kt`)
### Lifecycle & Position
- [ ] `connect(context: Context)`
- [ ] `disconnect()`
- [ ] `onForeground()`
- [ ] `positionMs(): Long`
- [ ] `currentPositionMs(): Long`
- [ ] `persistState()`
- [ ] `restoreSavedPlaybackState(c: MediaController?)`
- [ ] `recordCurrentPlaybackEnd(...)`

### Playback Control
- [ ] `play(songs, startIndex, ...)`
- [ ] `playOrResumePlaylist(...)`
- [ ] `shufflePlayOrToggle(...)`
- [ ] `togglePlay()`
- [ ] `next()`
- [ ] `nextFromSwipe(onOutcome)`
- [ ] `previous()`
- [ ] `previousFromSwipe(onOutcome)`
- [ ] `seekTo(ms: Long)`
- [ ] `jumpTo(i: Int)`
- [ ] `jumpToQid(qid: String)`
- [ ] `cycleRepeat()`
- [ ] `cycleShuffle(context: Context?)`
- [ ] `toggleShuffle()`
- [ ] `setHiRes(on: Boolean)`

### Queue Manipulation
- [ ] `playNext(song, surface)`
- [ ] `enqueue(song, surface)`
- [ ] `moveToTop(qid: String)` / `moveToTop(from: Int)`
- [ ] `clearUserQueue(): Boolean`
- [ ] `clearUpcoming()`
- [ ] `removeItems(qids: Collection<String>): Int`
- [ ] `removeItem(qid: String)`
- [ ] `removeAt(i: Int)`
- [ ] `moveToUserQueue(qids: Collection<String>): Int`
- [ ] `reorder(qid: String, newPosition: Int): Boolean`
- [ ] `move(from: Int, to: Int)`

### Radio / Autoplay / Artwork / Network
- [ ] `startRadio(song, attribution)`
- [ ] `startArtistRadio(seed, attribution)`
- [ ] `playSimilarSongs(seed, attribution)`
- [ ] `loadSmartShuffleRecommendations()`
- [ ] `onQueueExhaustedAutoplay(seedSong: Song?)`
- [ ] `onAutoplayToggledOn()`
- [ ] `onAutoplayToggledOff()`
- [ ] `onNetworkRegained()`
- [ ] `requestRunwayRefill(...)`
- [ ] `updateResolvedTrackArtwork(...)`
- [ ] `playbackSourceSummary(): Pair<String, String>`
- [ ] `isPlaylistSessionActive(playlistId)` / `isPlaylistSessionPlaying(playlistId)` / `isPlaylistSessionPaused(playlistId)`
- [ ] `showStreamingBrokenBanner(message)` / `dismissStreamingBrokenBanner()`
- [ ] `triggerRadioBanner(title)` / `dismissRadioBanner()`

---

## 4. `PlaybackService` Responsibilities (`playback/PlaybackService.kt`)
- [ ] `MediaSessionService` & `onGetSession()` / notification PendingIntent
- [ ] `onTaskRemoved()` & `onDestroy()` clean release
- [ ] `onTrimMemory()` cache/buffer safety
- [ ] DataSource routing: Media3 offline downloads cache (`VelvetDownloads`) → legacy `filesDir/downloads/<id>` → streaming cache (`media2`) → network
- [ ] `ChunkedRangeDataSource` for YouTube `googlevideo.com` URLs with `clen` (512 KB pieces, max 6 attempts, fixed `close()`)
- [ ] `StreamCacheKeys` rendition-scoped cache keys (`v3:<id>:<rendition>`)
- [ ] `NetworkLossDetector` + `ConnectivityManager.NetworkCallback` resume on validated network return
- [ ] `SameSourceRefreshPolicy` (first 403/410 refreshes same source without blocking client)
- [ ] `SourceSwitch` debug logging (old/new rendition, posMs, NO URLs)
- [ ] Crossfade / Deck player (`buildDeckPlayer`) & `UhqUpscalerProcessor`
- [ ] Equalizer / audio session broadcast (`ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` / `CLOSE`)
- [ ] Persistent playback state save/restore (`PersistedPlaybackState`)

---

## 5. Must Keep Working (Cross-Cutting Parity)
- [ ] Media notification & lock-screen controls
- [ ] Background playback
- [ ] Audio focus handling
- [ ] Headphone unplug (`ACTION_AUDIO_BECOMING_NOISY`)
- [ ] Gapless playback
- [ ] Crossfade
- [ ] Sleep timer (`SleepTimer`)
- [ ] EQ / UHQ upscaler (`EqualizerScreen`, `UhqUpscalerProcessor`)
- [ ] Lyrics auto-preload & sync (`LyricsController`, `Lyrics.kt`, `NowPlaying.kt`)
- [ ] Downloads & offline playback (`VelvetDownloads`, `Downloads.kt`)
- [ ] Likes, history & listening events (`Library`, `EventRecorder`)
- [ ] Data saver (`StreamResolver.dataSaver`)
- [ ] Quality badge (`rememberQuality` in `NowPlaying.kt`)
- [ ] Developer option toggle `New playback engine` (Phase 1, default OFF, requires restart)
