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
- [x] `MediaSessionService` & `onGetSession()` / notification PendingIntent (`EnginePlaybackService`)
- [x] `onTaskRemoved()` & `onDestroy()` clean release
- [x] `onTrimMemory()` cache/buffer safety (app-level `VelvetApp.onTrimMemory`)
- [x] DataSource routing: Media3 offline downloads cache (`VelvetDownloads`) → legacy `filesDir/downloads/<id>` → JioSaavn → Aeri `IOS_PRODUCER` → `VISIONOS` → legacy YT fallback
- [x] `ChunkedRangeDataSource` for YouTube `googlevideo.com` URLs with `clen` (512 KB pieces, max 6 attempts, fixed `close()`)
- [x] Rendition-scoped cache keys (`EngineSongKey`: `<id>|<source>_<rendition>|<size>`)
- [x] `NetworkLossDetector` + `ConnectivityManager.NetworkCallback` (`NET_CAPABILITY_VALIDATED`) resume on network return
- [x] 403/410 refresh once → 10-minute refusal block → next source (`EngineRefusalTracker`)
- [x] Structured logging (`EngineStream` / `EngineService` / `EngineQueue` / `EngineAutoplay`, NO URLs)
- [x] Crossfade / Aeri `SwapPlayer` (`EngineCrossfader` + `EngineSwapPlayer` with `ListenerSet`, audio focus handoff, explicit `active` delegates)
- [x] Equalizer / audio session broadcast (`ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` / `CLOSE`)
- [x] Persistent playback state save/restore (`EngineQueueStore` + 10s periodic checkpoint + one-time legacy import)

---

## 5. Must Keep Working (Cross-Cutting Parity)
- [x] Media notification & lock-screen controls
- [x] Background playback
- [x] Audio focus handling (`handleAudioFocus = true` + clean `SwapPlayer` transfer)
- [x] Headphone unplug (`setHandleAudioBecomingNoisy(true)`)
- [x] Gapless playback (ExoPlayer native playlist)
- [x] Crossfade (Aeri `SwapPlayer` zero-restart dual-player crossfade)
- [x] Sleep timer (`SleepTimer` observes `EnginePlaybackService.activeServicePlayer`)
- [x] EQ / audio session broadcast (`onAudioSessionIdChanged`)
- [x] Lyrics auto-preload & sync (`LyricsController`, `Lyrics.kt`, `NowPlaying.kt`)
- [x] Downloads & offline playback (`VelvetDownloads`, legacy file priority)
- [x] Likes, history & listening events (`Library`, `EventRecorder`)
- [x] Data saver (`dataSaver` read dynamically in `EngineResolvingMediaSource`)
- [x] Phase 6 cutover complete (`EnginePlaybackService` is now the sole registered `MediaSessionService` and default engine; experimental Developer toggle removed)

> Note: `playback/PlaybackService.kt` is no longer registered in `AndroidManifest.xml` and never runs as a service. A few static helper references (`DiagnosticRunner`, `DeveloperScreen` cache stats, `PlayerConnection` reload shim) remain safe and non-breaking.
