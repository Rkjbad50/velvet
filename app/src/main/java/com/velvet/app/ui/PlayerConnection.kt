package com.velvet.app.ui

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.velvet.app.VelvetApp
import com.velvet.app.data.BrowseItem
import com.velvet.app.data.PlaybackContext
import com.velvet.app.data.RecentType
import com.velvet.app.data.Song
import com.velvet.app.recommendation.engine.ExoSyncSerializer
import com.velvet.app.recommendation.engine.NextTapCoalescer
import com.velvet.app.recommendation.engine.QueueRefillSnapshot
import com.velvet.app.recommendation.engine.RefillDecision
import com.velvet.app.recommendation.engine.RunwayPolicy
import com.velvet.app.recommendation.engine.RunwayTrigger
import com.velvet.app.recommendation.filtering.SessionConsistency
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.PlaybackAttribution
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationSurface
import com.velvet.app.recommendation.model.SessionContract
import com.velvet.app.data.StreamResolver
import com.velvet.app.data.YouTube
import com.velvet.app.data.isDuplicateOf
import com.velvet.app.data.isOriginalMusicAudio
import com.velvet.app.data.isPureMusic
import com.velvet.app.data.isSameTrackAs
import com.velvet.app.playback.DismissedTrackRegistry
import com.velvet.app.playback.PersistedPlaybackState
import com.velvet.app.playback.PlaybackCheckpointScheduler
import com.velvet.app.playback.PlaybackService
import com.velvet.app.playback.PlaybackStateManager
import com.velvet.app.playback.PlaylistStart
import com.velvet.app.playback.QueueConsistencyGate
import com.velvet.app.playback.QueueExoAdapter
import com.velvet.app.playback.QueueItem
import com.velvet.app.playback.QueueManager
import com.velvet.app.playback.QueuePlayerSync
import com.velvet.app.playback.QueueState
import com.velvet.app.playback.ReconcileOutcome
import com.velvet.app.playback.ReconcileResult
import com.velvet.app.playback.RepeatMode
import com.velvet.app.playback.ShuffleMode
import com.velvet.app.playback.toMediaItem
import com.velvet.app.playback.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** The UI's handle on PlaybackService, mirrored into Compose state. */
object PlayerConnection {
    val queueManager = QueueManager(syncWithDismissedRegistry = true)

    var controller by mutableStateOf<MediaController?>(null)
        private set
    var current by mutableStateOf<Song?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var playWhenReady by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var savedInitialPositionMs by mutableLongStateOf(0L)
        private set
    private var optimisticPlayState: Boolean? = null
    private var optimisticPlayUntilMs: Long = 0L
    private var pendingSeekTargetMs: Long? = null
    private var pendingSeekUntilMs: Long = 0L
    private var pendingExpectedExoSongId: String? = null
    private var pendingExpectedExoUntilMs: Long = 0L
    private fun monoNowMs(): Long = System.nanoTime() / 1_000_000L
    var error by mutableStateOf<String?>(null)
    var brokenStreamingBanner by mutableStateOf<String?>(null)
        private set

    fun showStreamingBrokenBanner(message: String) {
        brokenStreamingBanner = message
    }

    fun dismissStreamingBrokenBanner() {
        brokenStreamingBanner = null
    }
    var currentPlaylistId by mutableStateOf<String?>(null)
        private set
    var currentPlaybackContext by mutableStateOf<PlaybackContext?>(null)
        private set
    var isRadioActive by mutableStateOf(false)
        private set
    var isArtistRadioActive by mutableStateOf(false)
        private set
    var radioSeedSong by mutableStateOf<Song?>(null)
        private set
    var activeRadioSessionId by mutableStateOf<String?>(null)
        private set
    var activeSessionContract by mutableStateOf<SessionContract?>(null)
        private set
    var radioBannerState by mutableStateOf<RadioBannerState?>(null)
        private set

    fun triggerRadioBanner(title: String) {
        radioBannerState = RadioBannerState(title = title, token = System.currentTimeMillis())
    }

    fun dismissRadioBanner() {
        radioBannerState = null
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    private val runwayBgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private val runwayMainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val exoSyncSerializer = ExoSyncSerializer(runwayMainScope)
    enum class AdvanceOutcome {
        ADVANCED,
        REPLAYED_CURRENT,
        REFILL_STARTED,
        NOTHING_TO_PLAY,
    }

    private var swipeOutcomeCallback: ((AdvanceOutcome) -> Unit)? = null

    private val nextTapCoalescer = NextTapCoalescer(
        scope = runwayMainScope,
        delayMs = RunwayPolicy.NEXT_COALESCE_WINDOW_MS,
    ) {
        val outcome = performNextAdvance()
        val cb = swipeOutcomeCallback
        swipeOutcomeCallback = null
        cb?.invoke(outcome)
    }
    @Volatile
    private var restoringPlaybackState = false
    private val checkpointScheduler = PlaybackCheckpointScheduler(
        scope = runwayBgScope,
        debounceMs = 300L,
        periodicIntervalMs = 15_000L,
        mainDispatcher = Dispatchers.Main.immediate,
        ioDispatcher = Dispatchers.IO,
        snapshotProvider = { buildPersistedStateOrNull() },
        onPersist = { state ->
            appContext?.let { ctx -> PlaybackStateManager.saveToDirectory(ctx.filesDir, state) }
        },
    )

    /**
     * Whether playback originated from a user-created local playlist.
     * Smart Shuffle is strictly restricted to user-created playlists only.
     */
    val isUserPlaylistActive: Boolean
        get() = currentPlaylistId != null && VelvetApp.library.data.value.playlists.any { it.id == currentPlaylistId }

    /** Human-readable (eyebrow, title) describing the active playback source for Spotify-style Queue headers. */
    fun playbackSourceSummary(): Pair<String, String> {
        if (isArtistRadioActive) {
            val artist = radioSeedSong?.artist?.takeIf { it.isNotBlank() } ?: current?.artist?.takeIf { it.isNotBlank() } ?: "Artist"
            return "PLAYING FROM ARTIST RADIO" to "$artist Radio"
        }
        if (isRadioActive) {
            val seedTitle = radioSeedSong?.title?.takeIf { it.isNotBlank() } ?: current?.title?.takeIf { it.isNotBlank() } ?: "Song"
            return "PLAYING FROM RADIO" to "$seedTitle Radio"
        }
        val ctx = currentPlaybackContext
        if (ctx != null && ctx.title.isNotBlank()) {
            val eyebrow = when (ctx.type) {
                RecentType.ALBUM -> "PLAYING FROM ALBUM"
                RecentType.ARTIST -> "PLAYING FROM ARTIST"
                RecentType.LOCAL_PLAYLIST, RecentType.REMOTE_PLAYLIST -> "PLAYING FROM PLAYLIST"
                RecentType.GENRE_MIX, RecentType.UNKNOWN -> "PLAYING FROM"
            }
            return eyebrow to ctx.title
        }
        val pid = currentPlaylistId
        if (!pid.isNullOrBlank()) {
            val playlistName = runCatching {
                VelvetApp.library.data.value.playlists.find { it.id == pid }?.name?.takeIf { it.isNotBlank() }
            }.getOrNull() ?: "Playlist"
            return "PLAYING FROM PLAYLIST" to playlistName
        }
        val albumName = current?.album?.takeIf { it.isNotBlank() }
        val contextSourceCount = queueState.sourceList.count {
            it.sourceType == com.velvet.app.playback.QueueSourceType.CONTEXT
        }
        if (contextSourceCount > 1 && albumName != null && !albumName.equals(current?.artist, ignoreCase = true)) {
            return "PLAYING FROM ALBUM" to albumName
        }
        val isAutoplay = runCatching { VelvetApp.library.data.value.autoplay }.getOrDefault(false)
        return if (isAutoplay) {
            "PLAYING FROM AUTOPLAY" to "Autoplay"
        } else {
            "PLAYING FROM QUEUE" to "Your Queue"
        }
    }

    /**
     * Returns true if the session belonging to [playlistId] is currently active in the queue.
     */
    fun isPlaylistSessionActive(playlistId: String?): Boolean {
        if (playlistId.isNullOrBlank()) return false
        return currentPlaylistId == playlistId && (current != null || queueManager.sourceList.isNotEmpty())
    }

    /**
     * Returns true if the session belonging to [playlistId] is actively playing audio.
     */
    fun isPlaylistSessionPlaying(playlistId: String?): Boolean {
        return isPlaylistSessionActive(playlistId) && isPlaying
    }

    /**
     * Returns true if the session belonging to [playlistId] is currently paused.
     */
    fun isPlaylistSessionPaused(playlistId: String?): Boolean {
        return isPlaylistSessionActive(playlistId) && !isPlaying && current != null
    }

    /**
     * Authoritative session-aware Play/Pause transport control for collection/playlist headers.
     * - Case B: Same playlist actively playing -> Pause playback without touching queue or position.
     * - Case C: Same playlist is paused -> Resume existing session exactly where paused without restarting!
     * - Case A/D/E: Different playlist, ended session, or new playback -> Start fresh sequential session.
     */
    fun playOrResumePlaylist(
        playlistId: String,
        songs: List<Song>,
        context: PlaybackContext? = null,
    ) {
        if (songs.isEmpty()) return

        if (isPlaylistSessionPlaying(playlistId)) {
            togglePlay()
        } else if (isPlaylistSessionPaused(playlistId)) {
            val currentSong = current
            if (currentSong != null && (songs.any { it.id == currentSong.id } || currentPlaylistId == playlistId)) {
                togglePlay()
            } else {
                play(songs, startIndex = 0, shuffled = false, playlistId = playlistId, context = context)
            }
        } else {
            play(songs, startIndex = 0, shuffled = false, playlistId = playlistId, context = context)
        }
    }

    /**
     * Authoritative session-aware Shuffle Play control for collection/playlist headers.
     * - If same playlist is already active:
     *   - If shuffle is OFF: enables shuffle mode without interrupting current track, and resumes if paused.
     *   - If shuffle is ALREADY ON: generates a fresh randomized reshuffle of remaining eligible tracks
     *     and displays visual confirmation ("Reshuffled queue 🔀"), resuming if paused.
     * - Otherwise starts a new shuffled playback session starting from a randomized track.
     */
    fun shufflePlayOrToggle(
        playlistId: String,
        songs: List<Song>,
        context: PlaybackContext? = null,
    ) {
        if (songs.isEmpty()) return

        if (isPlaylistSessionActive(playlistId)) {
            val currentSong = current
            if (currentSong != null && (songs.any { it.id == currentSong.id } || currentPlaylistId == playlistId)) {
                val allowSmart = isUserPlaylistActive
                if (queueManager.shuffleMode == ShuffleMode.OFF) {
                    queueManager.setShuffleMode(ShuffleMode.STANDARD, allowSmartShuffle = allowSmart)
                    VelvetApp.library.setPersistedShuffleMode("STANDARD")
                    syncQueueState()
                    syncToExoPlayer()
                } else {
                    // Running playlist already has shuffle on: reshuffle without repeating intrusive toasts
                    val activeMode = queueManager.shuffleMode
                    queueManager.setShuffleMode(activeMode, allowSmartShuffle = allowSmart)
                    syncQueueState()
                    syncToExoPlayer()
                }
                if (!isPlaying) {
                    togglePlay()
                }
                return
            }
        }

        val startIndex = (0 until songs.size).random()
        play(songs, startIndex = startIndex, shuffled = true, playlistId = playlistId, context = context)
    }

    /** Pure single source of truth queue state. */
    var queueState by mutableStateOf(queueManager.state)
        private set

    var isQueueLocked by mutableStateOf(false)

    val userQueue: List<QueueItem> get() = queueState.userQueue
    val upNext: List<QueueItem> get() = queueState.upNext
    val history: List<QueueItem> get() = queueState.history

    /** Whether shuffle is currently on. */
    var shuffle by mutableStateOf(false)
        private set
    var shuffleMode by mutableStateOf(ShuffleMode.OFF)
        private set
    private var activeParentAlbumArt: String? = null
    private val attemptedArtworkLookups = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * What the queue sheet shows: current song first (highlighted), then
     * user-queued items, then up-next. History is NEVER shown here.
     */
    var queue by mutableStateOf<List<QueueItem>>(emptyList())
        private set

    val upcomingNextSong: Song?
        get() = queueState.userQueue.firstOrNull()?.song
            ?: queueState.upNext.firstOrNull()?.song
            ?: if (queueState.repeatMode == RepeatMode.ALL) queueState.sourceList.firstOrNull()?.song else null

    val previousTrackSong: Song?
        get() = queueState.history.lastOrNull()?.song

    /** Always 0: the current item is always the first element of [queue]. */
    val index: Int get() = 0

    private fun syncQueueState(resetPositionOnTrackChange: Boolean = true) {
        val previousId = current?.id
        queueState = queueManager.state
        current = queueManager.current
        shuffle = queueManager.shuffle
        shuffleMode = queueManager.shuffleMode
        queue = queueManager.visibleQueue
        if (resetPositionOnTrackChange && current?.id != previousId) {
            savedInitialPositionMs = 0L
            pendingSeekTargetMs = null
            pendingSeekUntilMs = 0L
            durationMs = (current?.durationSec?.times(1000L)?.coerceAtLeast(0L) ?: 0L)
        }
        val anchorSong = current
        val aheadCount = queueManager.upNext.size
        val userQueueCount = queueManager.userQueue.size
        val playingNow = isPlaying
        runwayBgScope.launch {
            val langIds = runCatching {
                mapLanguagesToIso(VelvetApp.library.data.value.musicLanguages)
            }.getOrDefault(emptySet())
            val featRepo = runCatching { VelvetApp.trackFeatureRepository }.getOrNull()
            com.velvet.app.diagnostics.QueueHealthMonitor.recordQueueState(
                aheadCount = aheadCount,
                userQueueCount = userQueueCount,
                anchor = anchorSong,
                requestedLanguages = langIds,
                featureRepository = featRepo,
                isPlaying = playingNow,
            )
        }
        // PlaybackService.onTimelineChanged owns StreamResolver.prefetchUpcoming in production;
        // only prefetch here when running headless unit tests without a service/context.
        if (appContext == null && StreamResolver.resolveProviderForTest != null) {
            val upcomingIds = (queueManager.userQueue + queueManager.upNext)
                .take(StreamResolver.UPCOMING_PREFETCH_COUNT)
                .map { it.song.id }
            if (upcomingIds.isNotEmpty()) {
                StreamResolver.prefetchUpcoming(upcomingIds) { false }
            }
        }
        enrichActiveAndUpcomingArtworkIfNeeded()
        // Debounced UI-side queue writes skipped here because PlaybackService checkpoints on transition/pause/periodic.
    }

    fun updateResolvedTrackArtwork(
        songId: String,
        thumbUrl: String,
        albumArtFallback: String? = activeParentAlbumArt,
    ) {
        if (songId.isBlank() || thumbUrl.isBlank()) return
        com.velvet.app.playback.updateKnownSongArtwork(songId, thumbUrl)
        val merged = com.velvet.app.playback.CoverArtResolver.mergeTrackArtwork(
            existingTrackThumb = com.velvet.app.playback.getKnownSongArtwork(songId),
            candidateTrackThumb = thumbUrl,
            albumThumb = albumArtFallback,
            videoId = songId,
        ) ?: thumbUrl
        if (queueManager.updateSongArtwork(
                songId = songId,
                thumbUrl = merged,
                albumArtFallback = albumArtFallback,
                markSquareArtwork = true,
            )
        ) {
            syncQueueState(resetPositionOnTrackChange = false)
            val upcoming = (queueManager.userQueue + queueManager.upNext).map { it.song }
            exoSyncSerializer.submit {
                withController { c ->
                    QueueExoAdapter.refreshUpcomingMetadata(c, upcoming, activeParentAlbumArt)
                }
            }
        }
    }

    private fun enrichActiveAndUpcomingArtworkIfNeeded() {
        val parentArt = activeParentAlbumArt
        val candidates = (listOfNotNull(queueManager.current) +
            queueManager.userQueue.take(2).map { it.song } +
            queueManager.upNext.take(2).map { it.song })
            .distinctBy { it.id }
            .filter { song ->
                com.velvet.app.playback.CoverArtResolver.shouldAttemptTrackArtworkLookup(song, parentArt) &&
                    attemptedArtworkLookups.add("${song.id}|${parentArt.orEmpty()}")
            }
        if (candidates.isEmpty()) return

        val langState = com.velvet.app.data.LanguageLocaleConfig.fromSelectedLanguages(
            runCatching { VelvetApp.library.data.value.musicLanguages }.getOrDefault(emptyList()),
        )
        runwayBgScope.launch {
            for (song in candidates) {
                val cached = com.velvet.app.playback.CoverArtCache.get(song.id)
                val resolvedFromCache = cached?.takeIf {
                    !com.velvet.app.playback.CoverArtResolver.isGenericVideoFallbackThumb(it) && it != song.thumb
                }
                val fromNext = resolvedFromCache ?: runCatching {
                    com.velvet.app.data.YouTubeMusicInnertube.fetchTrackArtworkUrl(
                        videoId = song.id,
                        glOverride = langState.gl,
                        hlOverride = langState.hl,
                    )
                }.getOrNull()?.takeIf { it.isNotBlank() }

                val needSingleLookup = fromNext == null ||
                    com.velvet.app.playback.CoverArtResolver.isGenericVideoFallbackThumb(fromNext) ||
                    (parentArt != null && fromNext == parentArt)
                val resolved = if (needSingleLookup) {
                    runCatching {
                        com.velvet.app.data.YouTubeMusicInnertube.searchStrictSongArtwork(
                            title = song.title,
                            artist = song.artist,
                            glOverride = langState.gl,
                            hlOverride = langState.hl,
                        )
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: fromNext
                } else {
                    fromNext
                } ?: continue

                withContext(Dispatchers.Main) {
                    val merged = com.velvet.app.playback.CoverArtResolver.mergeTrackArtwork(
                        existingTrackThumb = song.thumb,
                        candidateTrackThumb = resolved,
                        albumThumb = activeParentAlbumArt,
                        videoId = song.id,
                    ) ?: return@withContext
                    updateResolvedTrackArtwork(song.id, merged, activeParentAlbumArt)
                }
            }
        }
    }

    private fun syncToExoPlayer(
        playlistStart: PlaylistStart? = null,
        isRadio: Boolean = isRadioActive,
        autoPlay: Boolean = true,
        startPositionMs: Long = 0L,
    ) {
        val directPlayer = controller ?: PlaybackService.player
        val parentArt = activeParentAlbumArt
        pendingExpectedExoSongId = queueManager.current?.id
        pendingExpectedExoUntilMs = monoNowMs() + 900L
        val isQueueOnlyMutation = directPlayer != null &&
            directPlayer.mediaItemCount > 0 &&
            directPlayer.currentMediaItem?.mediaId == queueManager.current?.id &&
            startPositionMs == 0L &&
            playlistStart == null
        val syncBlock: () -> Unit = {
            val targetPlayer = controller ?: PlaybackService.player
            if (targetPlayer != null) {
                QueueExoAdapter.syncToExoPlayer(
                    player = targetPlayer,
                    state = queueManager.state,
                    playlistStart = playlistStart,
                    isRadio = isRadio,
                    autoPlay = autoPlay,
                    startPositionMs = startPositionMs,
                    fallbackAlbumArt = parentArt,
                )
            } else {
                withController { c ->
                    QueueExoAdapter.syncToExoPlayer(
                        player = c,
                        state = queueManager.state,
                        playlistStart = playlistStart,
                        isRadio = isRadio,
                        autoPlay = autoPlay,
                        startPositionMs = startPositionMs,
                        fallbackAlbumArt = parentArt,
                    )
                }
            }
        }
        if (isQueueOnlyMutation) {
            exoSyncSerializer.submitCoalesced(150L, syncBlock)
        } else {
            exoSyncSerializer.submit(syncBlock)
        }
    }

    private fun persistedShuffleEnum(): ShuffleMode = when (VelvetApp.library.data.value.persistedShuffleMode) {
        "STANDARD" -> ShuffleMode.STANDARD
        "SMART" -> ShuffleMode.SMART
        else -> ShuffleMode.OFF
    }

    // ── Connection plumbing ──────────────────────────────────────────────────
    private var appContext: Context? = null
    private var started = false
    private var reconnectAttempts = 0
    private var reconnectJob: kotlinx.coroutines.Job? = null
    private var future: ListenableFuture<MediaController>? = null
    private val pending = ArrayDeque<(MediaController) -> Unit>()

    fun connect(context: Context) {
        appContext = context.applicationContext
        started = true
        VelvetApp.runwayControllerOrNull()?.startPeriodicTick(isPlayingProvider = { isPlaying }) {
            requestRunwayRefill(RunwayTrigger.PERIODIC_TICK)
        }
        // PlaybackService owns periodic checkpointing; PlayerConnection only flushes explicitly on disconnect/persistState().
        if (current == null) {
            val savedShuffle = persistedShuffleEnum()
            shuffleMode = savedShuffle
            shuffle = savedShuffle != ShuffleMode.OFF
            restoreSavedPlaybackState(null)
        }
        ensureConnected()
    }

    fun currentPositionMs(): Long = (controller?.currentPosition ?: savedInitialPositionMs).coerceAtLeast(0L)

    fun disconnect() {
        started = false
        reconnectJob?.cancel()
        reconnectJob = null
        smartShuffleJob?.cancel()
        smartShuffleJob = null
        nextTapCoalescer.cancel()
        VelvetApp.runwayControllerOrNull()?.stopPeriodicTick()
        checkpointScheduler.flushNow()
        checkpointScheduler.stop()
        VelvetApp.saveCoPlayGraphOrNull()
        future?.let(MediaController::releaseFuture)
        future = null
        controller = null
    }

    fun onForeground() {
        val c = controller ?: run {
            ensureConnected()
            return
        }
        if (c.mediaItemCount > 0) {
            reconcileFromPlayer(c, source = "lifecycle_foreground", force = true)
            syncBasicState(c)
        }
    }

    private fun ensureConnected() {
        val context = appContext ?: return
        if (!started || future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (this@PlayerConnection.controller === controller) {
                        this@PlayerConnection.controller = null
                        future = null
                        if (started) {
                            reconnectJob?.cancel()
                            val delayMs = minOf(400L * (1 shl reconnectAttempts.coerceAtMost(4)), 6_000L)
                            reconnectAttempts++
                            reconnectJob = runwayMainScope.launch {
                                kotlinx.coroutines.delay(delayMs)
                                ensureConnected()
                            }
                        }
                    }
                }
            })
            .buildAsync()
        future = f
        f.addListener({
            if (future !== f) { MediaController.releaseFuture(f); return@addListener }
            val c = runCatching { f.get() }.getOrNull()
            if (c == null) { future = null; error = "Couldn't connect to the player"; return@addListener }
            reconnectAttempts = 0
            c.addListener(listener)
            controller = c
            if (c.mediaItemCount == 0) {
                restoreSavedPlaybackState(c)
            } else {
                reconcileFromPlayer(c, source = "controller_connect", force = true)
            }
            syncBasicState(c)
            while (pending.isNotEmpty()) pending.removeFirst().invoke(c)
        }, ContextCompat.getMainExecutor(context))
    }

    private var trackStartedAt: Long = System.currentTimeMillis()
    private var lastRecordedEventSongId: String? = null

    fun recordCurrentPlaybackEnd(
        endReason: com.velvet.app.data.ListenEndReason? = null,
        adaptUpcomingQueue: Boolean = true,
    ) {
        val song = current ?: return
        if (song.id == lastRecordedEventSongId && endReason == null) return
        val posMs = controller?.currentPosition ?: savedInitialPositionMs
        val dur = if (durationMs > 0) durationMs else (song.durationSec.toLong() * 1000L)
        val pct = if (dur > 0) (posMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f

        val isCompletedThreshold = pct >= 0.70f || (dur > 0L && posMs > 0L && (dur - posMs) <= 15_000L)
        val reason = endReason ?: if (isCompletedThreshold) {
            com.velvet.app.data.ListenEndReason.COMPLETED
        } else if (posMs < 18_000L && (dur <= 0L || pct < 0.25f)) {
            com.velvet.app.data.ListenEndReason.SKIP_EARLY
        } else {
            com.velvet.app.data.ListenEndReason.SKIP_LATE
        }

        val ctx = when {
            isRadioActive -> com.velvet.app.data.ListenContext.AUTOPLAY
            currentPlaylistId != null -> com.velvet.app.data.ListenContext.PLAYLIST
            else -> com.velvet.app.data.ListenContext.QUEUE
        }
        val isLiked = VelvetApp.library.isLiked(song.id)
        val songGroupId = com.velvet.app.playback.SongIdentity.canonicalGroupId(song)
        val parsed = com.velvet.app.playback.SongIdentity.normalizeTitle(song.title)
        val artists = com.velvet.app.playback.SongIdentity.normalizeArtists(song.artist).toList()

        val event = com.velvet.app.data.ListenEvent(
            songGroupId = songGroupId,
            videoId = song.id,
            artistSet = artists,
            movie = parsed.movie ?: song.album,
            year = null,
            language = null,
            startedAt = trackStartedAt,
            playedMs = posMs,
            durationMs = dur,
            completionPct = pct,
            endReason = reason,
            context = ctx,
            liked = isLiked,
        )
        VelvetApp.library.recordListenEvent(event)
        when (reason) {
            com.velvet.app.data.ListenEndReason.COMPLETED,
            com.velvet.app.data.ListenEndReason.REPLAY ->
                VelvetApp.radioSessionManagerOrNull()?.onTrackCompletedOrLiked(song)
            com.velvet.app.data.ListenEndReason.SKIP_EARLY -> {
                VelvetApp.radioSessionManagerOrNull()?.onTrackSkippedEarly(song)
                if (adaptUpcomingQueue) {
                    com.velvet.app.diagnostics.DiagnosticsLogger.i(
                        "ALGO-DEBUG",
                        "SkipAdapt earlySkip='${song.title}' posMs=$posMs durMs=$dur pct=${(pct * 100).toInt()}%",
                    )
                    val pruned = queueManager.pruneAutoSuggestedOnEarlySkip(song)
                    if (pruned > 0) {
                        syncQueueState()
                        syncToExoPlayer(isRadio = isRadioActive)
                        if (VelvetApp.library.data.value.autoplay || isRadioActive) {
                            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION, seedId = song.id, force = true)
                        }
                    }
                }
            }
            else -> Unit
        }
        lastRecordedEventSongId = song.id
        trackStartedAt = System.currentTimeMillis()
    }

    var isAutoplayLoading by mutableStateOf(false)
        private set
    @Volatile
    private var refillStallStartedAtMs: Long? = null
    @Volatile
    private var refillStallAnchorId: String? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = syncBasicState(player)
        override fun onPlayerError(error: PlaybackException) {
            // Self-healing in PlaybackService handles transient HTTP 403 / Source error recovery silently.
            // Errors are still captured in DiagnosticsLogger & LastErrorTracker for Developer Options.
            this@PlayerConnection.error = null
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED &&
                (VelvetApp.library.data.value.autoplay || isRadioActive) &&
                queueManager.repeatMode != RepeatMode.ONE &&
                queueManager.userQueue.isEmpty() &&
                queueManager.upNext.isEmpty()
            ) {
                val seed = current ?: queueManager.current ?: queueManager.history.lastOrNull()
                if (seed != null) {
                    val instantAdded = takePreparedInstantSeed(seed)
                    if (instantAdded) {
                        recordCurrentPlaybackEnd(endReason = com.velvet.app.data.ListenEndReason.COMPLETED)
                        val adv = queueManager.advance(manual = false)
                        if (adv != null) {
                            syncQueueState()
                            syncToExoPlayer()
                            requestRunwayRefill(RunwayTrigger.TRACK_CHANGE)
                            return
                        }
                    }
                    requestRunwayRefill(
                        trigger = RunwayTrigger.TRACK_CHANGE,
                        seedId = seed.id,
                        autoPlayNext = true,
                        force = true,
                    )
                }
            }
        }
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            val c = controller ?: return
            val isNaturalTransition = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            val exoSong = mediaItem?.toSong() ?: c.currentMediaItem?.toSong()
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
                exoSong != null &&
                exoSong.id == (current?.id ?: queueManager.current?.id)
            ) {
                recordCurrentPlaybackEnd(endReason = com.velvet.app.data.ListenEndReason.REPLAY)
                trackStartedAt = System.currentTimeMillis()
                lastRecordedEventSongId = null
                savedInitialPositionMs = 0L
                pendingSeekTargetMs = null
                pendingSeekUntilMs = 0L
                queueManager.advance(manual = false)
                syncQueueState(resetPositionOnTrackChange = false)
                requestRunwayRefill(RunwayTrigger.TRACK_CHANGE)
                return
            }
            reconcileFromPlayer(
                p = c,
                source = "transition_$reason",
                force = isNaturalTransition || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
                recordExpectedSingleStepMismatch = !isNaturalTransition,
                isNaturalTrackEnd = (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO),
            )
        }
    }

    /**
     * Reconciles [queueManager] and UI state (`current`) to ExoPlayer's authoritative item,
     * fixing any multi-step background/idle desync without duplicating or skipping tracks.
     */
    private fun reconcileFromPlayer(
        p: Player,
        source: String,
        force: Boolean,
        recordExpectedSingleStepMismatch: Boolean = true,
        isNaturalTrackEnd: Boolean = false,
    ): ReconcileResult? {
        val mediaItem = p.currentMediaItem ?: return null
        val exoSong = mediaItem.toSong()
        if (exoSong.id.isBlank()) return null

        val prevCurrent = queueManager.current ?: current
        val prevQueueCurrentId = queueManager.current?.id
        val nowMs = monoNowMs()

        if (prevQueueCurrentId != null && prevQueueCurrentId == exoSong.id) {
            val mediaArtwork = mediaItem.mediaMetadata.artworkUri?.toString()?.takeIf { it.isNotBlank() }
            if (mediaArtwork != null) {
                val merged = com.velvet.app.playback.CoverArtResolver.mergeTrackArtwork(
                    existingTrackThumb = prevCurrent?.thumb,
                    candidateTrackThumb = mediaArtwork,
                    albumThumb = activeParentAlbumArt,
                    videoId = exoSong.id,
                )
                if (merged != null && merged != prevCurrent?.thumb) {
                    com.velvet.app.playback.updateKnownSongArtwork(exoSong.id, merged)
                    queueManager.updateSongArtwork(
                        songId = exoSong.id,
                        thumbUrl = merged,
                        albumArtFallback = activeParentAlbumArt,
                        markSquareArtwork = true,
                    )
                }
            }
            if (current?.id != queueManager.current?.id || current != queueManager.current) {
                syncQueueState(resetPositionOnTrackChange = (current?.id != queueManager.current?.id))
            }
            return ReconcileResult(queueManager.state, ReconcileOutcome.NO_OP)
        }

        val canCheckPending = !force && pendingExpectedExoSongId != null && nowMs < pendingExpectedExoUntilMs
        if (canCheckPending && exoSong.id != pendingExpectedExoSongId) {
            return null
        }

        if (prevCurrent != null && prevCurrent.id != exoSong.id) {
            val endReason = if (isNaturalTrackEnd) com.velvet.app.data.ListenEndReason.COMPLETED else null
            recordCurrentPlaybackEnd(endReason = endReason)
        }

        val result = QueuePlayerSync.reconcileIfChanged(
            queueManager = queueManager,
            playerSong = exoSong,
            source = source,
            pendingExpectedSongId = pendingExpectedExoSongId,
            pendingExpectedUntilMs = pendingExpectedExoUntilMs,
            nowMs = nowMs,
            force = force,
            recordExpectedSingleStepMismatch = recordExpectedSingleStepMismatch,
        ) ?: return null

        if (result.outcome != ReconcileOutcome.NO_OP) {
            pendingExpectedExoSongId = null
            pendingExpectedExoUntilMs = 0L
            trackStartedAt = System.currentTimeMillis()
            lastRecordedEventSongId = null
            syncQueueState(resetPositionOnTrackChange = true)
            syncToExoPlayer(autoPlay = p.playWhenReady)
            requestRunwayRefill(RunwayTrigger.TRACK_CHANGE)
        }
        return result
    }

    /** Syncs basic playback state (play/pause/buffer/duration/repeat) from ExoPlayer. */
    private fun syncBasicState(p: Player) {
        val exoCurrent = p.currentMediaItem?.toSong()
        reconcileFromPlayer(p, source = "sync_basic_state", force = false)

        val nowMs = monoNowMs()
        val exoPlayIntended = p.playWhenReady && p.playbackState != Player.STATE_ENDED
        val activeOpt = optimisticPlayState?.takeIf { nowMs < optimisticPlayUntilMs }
        if (optimisticPlayState != null && (nowMs >= optimisticPlayUntilMs || exoPlayIntended == optimisticPlayState)) {
            optimisticPlayState = null
        }
        val effectiveOpt = if (optimisticPlayState != null && nowMs < optimisticPlayUntilMs) optimisticPlayState else activeOpt
        val displayedPlaying = PlaybackControlSync.resolveDisplayedPlaying(
            exoIsPlaying = p.isPlaying,
            exoPlayWhenReady = p.playWhenReady,
            exoPlaybackState = p.playbackState,
            stateEnded = Player.STATE_ENDED,
            stateBuffering = Player.STATE_BUFFERING,
            optimisticPlay = effectiveOpt,
        )
        playWhenReady = effectiveOpt ?: exoPlayIntended
        isPlaying = displayedPlaying
        isBuffering = PlaybackControlSync.resolveDisplayedBuffering(
            exoPlaybackState = p.playbackState,
            stateBuffering = Player.STATE_BUFFERING,
            displayedPlaying = displayedPlaying,
            exoIsPlaying = p.isPlaying,
        )

        val liveDur = p.duration
        if (liveDur > 0L) {
            durationMs = liveDur
        } else if (durationMs <= 0L) {
            durationMs = current?.durationSec?.times(1000L)?.coerceAtLeast(0L) ?: 0L
        }
        repeatMode = p.repeatMode

        val posSync = PlaybackControlSync.reconcilePositionMs(
            rawPosMs = p.currentPosition,
            pendingSeekMs = pendingSeekTargetMs,
            pendingUntilMs = pendingSeekUntilMs,
            nowMs = nowMs,
            savedPosMs = savedInitialPositionMs,
            hasMediaItems = p.mediaItemCount > 0,
            isPlayActive = p.isPlaying || exoPlayIntended,
        )
        if (posSync.clearPendingSeek) pendingSeekTargetMs = null
        savedInitialPositionMs = posSync.savedPositionMs
        if (p.isPlaying && exoCurrent != null && exoCurrent.id == current?.id && posSync.positionMs > 0L) {
            VelvetApp.eventRecorderOrNull()?.onPlaybackProgress(exoCurrent.id, posSync.positionMs, durationMs)
        }
    }

    private fun buildPersistedStateOrNull(): PersistedPlaybackState? {
        val exoSong = controller?.currentMediaItem?.toSong()
        val rawState = queueManager.state
        val reconciled = if (exoSong != null && exoSong.id.isNotBlank()) {
            QueueManager.reconcileTo(rawState, exoSong.id, exoSong).state
        } else {
            rawState
        }
        val cur = reconciled.current?.song ?: current ?: exoSong ?: return null
        val pos = controller?.currentPosition ?: savedInitialPositionMs
        return PersistedPlaybackState(
            song = cur,
            positionMs = pos.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            upNext = reconciled.upNext.map { it.song },
            userQueue = reconciled.userQueue.map { it.song },
            history = reconciled.history.map { it.song },
            sourceList = reconciled.sourceList.map { it.song },
            playlistId = currentPlaylistId,
            contextTitle = currentPlaybackContext?.title,
            contextType = currentPlaybackContext?.type?.name,
            isRadio = isRadioActive,
            isArtistRadio = isArtistRadioActive,
            radioSeedSong = radioSeedSong,
            sessionContract = activeSessionContract,
            shuffleMode = reconciled.shuffleMode,
            repeatMode = reconciled.repeatMode,
            removedSongIds = reconciled.removedSongIds,
            removedGroupIds = reconciled.removedGroupIds,
            removedRecordingIds = reconciled.removedRecordingIds,
        )
    }

    fun persistState() {
        if (appContext == null) return
        checkpointScheduler.flushNow()
    }

    fun restoreSavedPlaybackState(c: MediaController? = controller) {
        val context = appContext ?: return
        val saved = PlaybackStateManager.load(context)
            ?: VelvetApp.library.data.value.recent.firstOrNull()?.let {
                PersistedPlaybackState(
                    song = it,
                    durationMs = it.durationSec * 1000L,
                )
            } ?: return

        restoringPlaybackState = true
        try {
            val song = saved.song
            current = song
            currentPlaylistId = saved.playlistId
            currentPlaybackContext = saved.contextTitle?.takeIf { it.isNotBlank() }?.let { title ->
                val resolvedType = saved.contextType?.let { typeName ->
                    runCatching { RecentType.valueOf(typeName) }.getOrNull()
                } ?: RecentType.UNKNOWN
                PlaybackContext(
                    id = saved.playlistId ?: title,
                    type = resolvedType,
                    title = title,
                )
            }
            isRadioActive = saved.isRadio
            isArtistRadioActive = saved.isRadio && saved.isArtistRadio
            radioSeedSong = saved.radioSeedSong ?: if (saved.isRadio) song else null

            val libData = VelvetApp.library.data.value
            val featureRepo = currentFeatureRepository()
            val artistMap = currentArtistLanguageMap()
            val contractForSaved = saved.sessionContract ?: if (saved.isRadio || libData.autoplay) {
                val seed = saved.radioSeedSong ?: saved.song
                val mode = when {
                    saved.isArtistRadio -> RecommendationMode.ARTIST_RADIO
                    saved.isRadio -> RecommendationMode.SONG_RADIO
                    else -> RecommendationMode.AUTOPLAY_REFILL
                }
                SessionConsistency.buildContract(seed, mode, featureRepo, artistMap, saved.savedAt)
            } else null
            // Restore the user's persisted queue verbatim — do NOT let SessionConsistency.sanitizeRestored
            // silently delete saved upNext/userQueue tracks on app restart.
            val sanitizedSaved = saved
            applySessionContract(
                if (sanitizedSaved.isRadio) sanitizedSaved.sessionContract ?: contractForSaved else contractForSaved,
            )

            savedInitialPositionMs = saved.positionMs
            durationMs = if (saved.durationMs > 0L) saved.durationMs else (song.durationSec * 1000L)

            val resolvedSavedShuffle = if (sanitizedSaved.shuffleMode != ShuffleMode.OFF) {
                sanitizedSaved.shuffleMode
            } else if (sanitizedSaved.upNext.isEmpty() && sanitizedSaved.sourceList.isEmpty()) {
                persistedShuffleEnum()
            } else {
                ShuffleMode.OFF
            }
            val effectiveSaved = sanitizedSaved.copy(shuffleMode = resolvedSavedShuffle)
            DismissedTrackRegistry.restore(
                videoIds = effectiveSaved.removedSongIds,
                groupIds = effectiveSaved.removedGroupIds,
                recordingIds = effectiveSaved.removedRecordingIds,
            )
            queueManager.restore(effectiveSaved, allowSmartShuffle = isUserPlaylistActive)
            syncQueueState(resetPositionOnTrackChange = false)

            if (c != null) {
                syncToExoPlayer(
                    playlistStart = null,
                    isRadio = saved.isRadio,
                    autoPlay = false,
                    startPositionMs = saved.positionMs,
                )
            }
            if (VelvetApp.library.data.value.autoplay || saved.isRadio) {
                requestRunwayRefill(RunwayTrigger.APP_START_OR_RESTORE, seedId = song.id)
            }
        } finally {
            restoringPlaybackState = false
        }
    }

    private fun withController(replaces: Boolean = false, action: (MediaController) -> Unit) {
        val c = controller
        if (c != null) { action(c); return }
        if (replaces) pending.clear()
        pending.addLast(action)
        ensureConnected()
    }

    // ── Playback commands ────────────────────────────────────────────────────

    private fun currentRepeatLabel(): String = when (queueManager.repeatMode) {
        RepeatMode.ONE -> "ONE"
        RepeatMode.ALL -> "ALL"
        RepeatMode.OFF -> "OFF"
    }

    fun play(
        songs: List<Song>,
        startIndex: Int = 0,
        shuffled: Boolean = false,
        radio: Boolean = false,
        isArtistRadio: Boolean = false,
        playlistId: String? = null,
        context: PlaybackContext? = null,
        attribution: PlaybackAttribution = PlaybackAttribution(),
    ) {
        if (songs.isEmpty()) return
        val outgoingPos = controller?.currentPosition ?: savedInitialPositionMs
        val outgoingDur = durationMs
        if (current != null) {
            recordCurrentPlaybackEnd(endReason = null, adaptUpcomingQueue = false)
        }
        if (context != null) {
            VelvetApp.library.addContextRecent(context)
        }
        val albumFallback = context?.artworkUrl?.trim()?.takeIf { it.isNotBlank() }
        activeParentAlbumArt = albumFallback
        val preparedSongs = com.velvet.app.playback.CoverArtResolver.applyInitialKnownArtwork(songs, albumFallback)
        currentPlaylistId = playlistId
        currentPlaybackContext = context
        isRadioActive = radio
        isArtistRadioActive = if (radio) isArtistRadio else false
        radioSeedSong = if (radio) (preparedSongs.getOrNull(startIndex) ?: preparedSongs.firstOrNull()) else null
        if (!radio) {
            activeRadioSessionId = null
            val freshSeed = preparedSongs.getOrNull(startIndex) ?: preparedSongs.firstOrNull()
            if (freshSeed != null) {
                VelvetApp.radioSessionManagerOrNull()?.startSession(
                    anchor = freshSeed,
                    mode = attribution.mode ?: RecommendationMode.AUTOPLAY_REFILL,
                    sessionId = UUID.randomUUID().toString(),
                )
            } else {
                VelvetApp.radioSessionManagerOrNull()?.clearSession()
            }
            dismissRadioBanner()
        } else {
            activeRadioSessionId = attribution.recommendationSessionId ?: activeRadioSessionId
        }
        val sessionSeed = preparedSongs.getOrNull(startIndex) ?: preparedSongs.firstOrNull()
        val shouldFreezeSession = radio ||
            VelvetApp.library.data.value.autoplay ||
            attribution.mode != null
        if (shouldFreezeSession && sessionSeed != null) {
            val mode = if (radio) {
                if (isArtistRadio) RecommendationMode.ARTIST_RADIO else RecommendationMode.SONG_RADIO
            } else {
                attribution.mode ?: RecommendationMode.AUTOPLAY_REFILL
            }
            applySessionContract(freezeSessionContract(sessionSeed, mode))
        } else {
            applySessionContract(null)
        }
        val isUserPlaylist = playlistId != null && VelvetApp.library.data.value.playlists.any { it.id == playlistId }
        val start = playlistId?.let { PlaylistStart(it, UUID.randomUUID().toString()) }
        val savedShuffleMode = persistedShuffleEnum()
        val effectiveShuffled = shuffled || (!radio && preparedSongs.size > 1 && savedShuffleMode != ShuffleMode.OFF)
        if (shuffled) {
            VelvetApp.library.setPersistedShuffleMode("STANDARD")
        }

        com.velvet.app.playback.DismissedTrackRegistry.clear()
        queueManager.start(preparedSongs, startIndex, effectiveShuffled)
        // Restore persisted Smart Shuffle strictly on user-created playlists; keep Standard elsewhere without clobbering stored mode
        val shouldApplySmart = !shuffled && !radio && preparedSongs.size > 1 && savedShuffleMode == ShuffleMode.SMART && isUserPlaylist
        if (shouldApplySmart) {
            queueManager.setShuffleMode(ShuffleMode.SMART, allowSmartShuffle = true)
        } else if (!isUserPlaylist && queueManager.shuffleMode == ShuffleMode.SMART) {
            queueManager.setShuffleMode(if (effectiveShuffled) ShuffleMode.STANDARD else ShuffleMode.OFF, allowSmartShuffle = false)
        }

        val resolvedContextId = playlistId ?: context?.id
        val effectiveSurface = when {
            attribution.surface != RecommendationSurface.OTHER -> attribution.surface
            playlistId != null || context?.type == RecentType.LOCAL_PLAYLIST || context?.type == RecentType.ALBUM || context?.type == RecentType.REMOTE_PLAYLIST ->
                RecommendationSurface.LIBRARY
            radio -> if (isArtistRadio) RecommendationSurface.ARTIST_RADIO else RecommendationSurface.SONG_RADIO
            else -> RecommendationSurface.OTHER
        }
        val effectiveAttribution = attribution.copy(
            surface = effectiveSurface,
            playlistContextId = attribution.playlistContextId ?: resolvedContextId,
            mode = attribution.mode ?: if (radio) {
                if (isArtistRadio) RecommendationMode.ARTIST_RADIO else RecommendationMode.SONG_RADIO
            } else null,
        )
        queueManager.current?.let { activeTrack ->
            VelvetApp.eventRecorderOrNull()?.let { rec ->
                if (playlistId != null || context?.type == RecentType.LOCAL_PLAYLIST || context?.type == RecentType.REMOTE_PLAYLIST || context?.type == RecentType.ALBUM) {
                    rec.recordPlaylistStarted(resolvedContextId ?: activeTrack.id, effectiveSurface)
                }
                rec.onPlayRequested(
                    song = activeTrack,
                    attribution = effectiveAttribution,
                    isRadioSession = radio,
                    outgoingPositionMs = outgoingPos,
                    outgoingDurationMs = outgoingDur,
                    repeatModeLabel = currentRepeatLabel(),
                )
            }
        }

        runwayBgScope.launch {
            com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(preparedSongs)
        }
        val isAutoplayOn = VelvetApp.library.data.value.autoplay || radio
        if (isAutoplayOn && queueManager.upNext.isEmpty()) {
            queueManager.current?.let { seedTrack ->
                takePreparedInstantSeed(seedTrack)
            }
        }

        savedInitialPositionMs = 0L
        pendingSeekTargetMs = null
        pendingSeekUntilMs = 0L
        optimisticPlayState = true
        optimisticPlayUntilMs = monoNowMs() + 750L
        playWhenReady = true
        isPlaying = true

        syncQueueState()
        syncToExoPlayer(playlistStart = start, isRadio = radio)
        if (queueManager.shuffleMode == ShuffleMode.SMART && isUserPlaylist) {
            loadSmartShuffleRecommendations()
        }

        if (isAutoplayOn) {
            queueManager.current?.id?.let {
                requestRunwayRefill(
                    trigger = RunwayTrigger.TRACK_CHANGE,
                    seedId = it,
                    force = queueManager.upNext.isEmpty(),
                )
            }
            // Prefetch next upcoming track off main without competing on current anchor
            queueManager.upNext.firstOrNull()?.song?.let {
                StreamResolver.prefetchRelated(it)
            }
        }
    }

    /**
     * Cycle shuffle mode.
     * When playing from a user-created playlist: OFF -> STANDARD -> SMART -> OFF.
     * Everywhere else (standalone songs, search results, artist, albums): SMART is disabled,
     * so it cycles strictly between OFF <-> STANDARD (ON).
     */
    fun cycleShuffle(context: Context? = null) {
        val activeSong = queueManager.current ?: current
        if (activeSong == null) {
            (context ?: appContext)?.let {
                runCatching { Toast.makeText(it, "Nothing playing right now", Toast.LENGTH_SHORT).show() }
            }
            return
        }
        // Re-anchor QueueManager if UI/ExoPlayer has an active track but queueManager.current became null
        if (queueManager.current == null) {
            queueManager.start(listOf(activeSong), startIndex = 0, shuffled = false)
        }
        // Exact Spotify behavior: Smart Shuffle is ONLY allowed on user-owned playlists
        // (never on Autoplay, Radio, premade YT playlists, or albums).
        val allowSmart = isUserPlaylistActive && !isRadioActive &&
            (queueManager.upNext.isNotEmpty() || queueManager.sourceList.size > 1)
        val newMode = queueManager.cycleShuffleMode(allowSmartShuffle = allowSmart)
        VelvetApp.library.setPersistedShuffleMode(newMode.name)
        syncQueueState()
        syncToExoPlayer()

        if (newMode != ShuffleMode.OFF && (VelvetApp.library.data.value.autoplay || isRadioActive)) {
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION, seedId = activeSong.id)
        }

        if (newMode == ShuffleMode.SMART) {
            loadSmartShuffleRecommendations()
        } else {
            smartShuffleJob?.cancel()
        }
    }

    /**
     * Toggle shuffle. When turning ON: Fisher-Yates reshuffle of sourceList
     * excluding current song and userQueue items. Current track is NOT interrupted.
     * When turning OFF: restore linear order from sourceList after current position.
     */
    fun toggleShuffle() {
        cycleShuffle(appContext)
    }

    /**
     * Spotify-style Smart Shuffle: strictly scoped to user-created playlists (never Autoplay,
     * Radio, premade YT playlists, or albums). Silently injects matching tracks with zero toast.
     */
    private var smartShuffleJob: kotlinx.coroutines.Job? = null

    fun loadSmartShuffleRecommendations() {
        if (!isUserPlaylistActive || isRadioActive) return
        val currentSong = current ?: return
        val seeds = (listOf(currentSong) + queueManager.sourceList.shuffled().take(2))
            .distinctBy { it.id }

        smartShuffleJob?.cancel()
        smartShuffleJob = runwayBgScope.launch {
            try {
                val snapshot = (
                    queueManager.sourceList +
                        queueManager.history +
                        listOfNotNull(queueManager.current) +
                        queueManager.userQueue.map { it.song }
                    )
                val libData = VelvetApp.library.data.value
                val (langIds, _) = frozenLanguagePolicy(
                    fallback = mapLanguagesToIso(libData.musicLanguages),
                    fallbackAllowMixed = libData.allowMixedLanguagesInAutoplay,
                )
                val candidates = mutableListOf<Song>()
                for (seed in seeds) {
                    val result = runCatching {
                        VelvetApp.recommendationEngine.nextSimilar(
                            seed = seed,
                            contextSnapshot = snapshot + candidates,
                            mode = RecommendationMode.AUTOPLAY_REFILL,
                            limit = 6,
                            queueSongs = queueManager.upNext.map { it.song },
                            userQueueSongs = queueManager.userQueue.map { it.song },
                            recentSongs = queueManager.history.takeLast(6),
                            requestedLanguageIds = langIds,
                        )
                    }.getOrNull()
                    if (result != null) {
                        candidates.addAll(result.candidates.map { it.song })
                    }
                }

                // Fallback to direct YouTube Music related songs if the engine returned too few
                if (candidates.distinctBy { it.id }.size < 4) {
                    val fallbackRelated = runCatching {
                        StreamResolver.related(currentSong.id, seedHint = currentSong)
                    }.getOrDefault(emptyList())
                    candidates.addAll(fallbackRelated)
                }

                val existingIds = snapshot.map { it.id }.toSet()
                val distinct = candidates
                    .filterNot { it.id in existingIds }
                    .filterNot { com.velvet.app.playback.DismissedTrackRegistry.isDismissed(it) }
                    .distinctBy { it.id }
                val gated = filterGeneratedCandidates(distinct, currentSong).ifEmpty { distinct }.take(12)

                withContext(Dispatchers.Main) {
                    if (queueManager.shuffleMode == ShuffleMode.SMART && gated.isNotEmpty()) {
                        val beforeSmartCount = queueManager.upNext.count { it.isSmartRecommended }
                        VelvetApp.eventRecorderOrNull()?.registerAutoplayCandidates(
                            requestId = UUID.randomUUID().toString(),
                            candidates = gated,
                            mode = RecommendationMode.AUTOPLAY_REFILL,
                            sourceId = "smart_shuffle",
                        )
                        queueManager.injectSmartRecommendations(gated)
                        val afterSmartCount = queueManager.upNext.count { it.isSmartRecommended }
                        syncQueueState()
                        syncToExoPlayer()
                        android.util.Log.i(
                            "SmartShuffle",
                            "Injected $afterSmartCount smart tracks (was $beforeSmartCount) from ${gated.size} candidates",
                        )
                    } else {
                        android.util.Log.w("SmartShuffle", "No fresh candidates found for seed=${currentSong.id}")
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("SmartShuffle", "Failed to load smart recommendations", e)
            }
        }
    }

    /** Add song to play immediately after current. */
    fun playNext(song: Song, surface: RecommendationSurface = RecommendationSurface.PLAYER_NEXT) {
        val isAlreadyQueued = (listOfNotNull(current) + queueManager.upNext.map { it.song } + queueManager.userQueue.map { it.song })
            .any { it.id == song.id || com.velvet.app.playback.SongIdentity.isStrictMatch(it, song) }
        if (isAlreadyQueued) {
            appContext?.let { Toast.makeText(it, "Already in your queue", Toast.LENGTH_SHORT).show() }
        }

        VelvetApp.sessionHistory.record(song)
        VelvetApp.eventRecorderOrNull()?.recordQueuePlayNext(song, surface)
        if (controller?.mediaItemCount == 0 || current == null) {
            play(listOf(song), attribution = PlaybackAttribution(surface = surface))
            return
        }
        queueManager.playNext(song)
        syncQueueState()
        syncToExoPlayer()
        requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        if (!isAlreadyQueued) {
            appContext?.let { Toast.makeText(it, "\"${song.title}\" will play next", Toast.LENGTH_SHORT).show() }
        }
    }

    /** Add song to end of queue. */
    fun enqueue(song: Song, surface: RecommendationSurface = RecommendationSurface.PLAYER_NEXT) {
        val isAlreadyQueued = (listOfNotNull(current) + queueManager.upNext.map { it.song } + queueManager.userQueue.map { it.song })
            .any { it.id == song.id || com.velvet.app.playback.SongIdentity.isStrictMatch(it, song) }
        if (isAlreadyQueued) {
            appContext?.let { Toast.makeText(it, "Already in your queue", Toast.LENGTH_SHORT).show() }
        }

        VelvetApp.sessionHistory.record(song)
        VelvetApp.eventRecorderOrNull()?.recordQueueAdded(song, surface)
        if (controller?.mediaItemCount == 0 || current == null) {
            play(listOf(song), attribution = PlaybackAttribution(surface = surface))
            return
        }
        val added = queueManager.enqueue(song)
        if (!added && !isAlreadyQueued) {
            appContext?.let { Toast.makeText(it, "\"${song.title}\" already in queue", Toast.LENGTH_SHORT).show() }
            return
        }
        syncQueueState()
        syncToExoPlayer()
        requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        if (!isAlreadyQueued) {
            appContext?.let { Toast.makeText(it, "Added to queue", Toast.LENGTH_SHORT).show() }
        }
    }

    /** Move a queue item (by qid) to the top of the upcoming list (play next). */
    fun moveToTop(qid: String) {
        if (isQueueLocked) return
        val moved = queueManager.moveToTop(qid)
        if (moved) {
            syncQueueState()
            syncToExoPlayer()
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        }
    }

    /** Clear all manually user-queued items ("Next in queue"), preserving current and upcoming context. */
    fun clearUserQueue(): Boolean {
        if (isQueueLocked) return false
        val cleared = queueManager.clearUserQueue()
        if (cleared) {
            syncQueueState()
            syncToExoPlayer()
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        }
        return cleared
    }

    /** Batch-remove multiple queued tracks by [qids] in one atomic queue update. */
    fun removeItems(qids: Collection<String>): Int {
        if (isQueueLocked || qids.isEmpty()) return 0
        val removed = queueManager.removeItems(qids)
        if (removed.isNotEmpty()) {
            for (item in removed) {
                if (!DismissedTrackRegistry.isDismissed(item.song)) {
                    DismissedTrackRegistry.recordDismissal(item)
                }
                VelvetApp.eventRecorderOrNull()?.recordQueueRemoved(
                    song = item.song,
                    wasModelRecommended = item.isSmartRecommended,
                )
            }
            syncQueueState()
            syncToExoPlayer()
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        }
        return removed.size
    }

    /** Move selected upcoming items into the bottom of userQueue ("Next in queue"). */
    fun moveToUserQueue(qids: Collection<String>): Int {
        if (isQueueLocked || qids.isEmpty()) return 0
        val targetSet = qids.toSet()
        val movedSongs = queueManager.upNext.filter { it.qid in targetSet }.map { it.song }
        val movedCount = queueManager.moveToUserQueue(targetSet)
        if (movedCount > 0) {
            for (song in movedSongs) {
                VelvetApp.eventRecorderOrNull()?.recordQueueAdded(song, RecommendationSurface.PLAYER_NEXT)
            }
            syncQueueState()
            syncToExoPlayer()
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        }
        return movedCount
    }

    /** Remove a queue item by qid. */
    fun removeItem(qid: String) {
        if (isQueueLocked) return
        val removingCurrent = (qid == "current" || qid == queueState.current?.qid)
        val outgoing = current
        val outgoingPos = controller?.currentPosition ?: savedInitialPositionMs
        val outgoingDur = durationMs
        val itemToDismiss = queueManager.upNext.find { it.qid == qid } ?: queueManager.userQueue.find { it.qid == qid }
        val removed = queueManager.removeItem(qid)
        if (removed) {
            if (itemToDismiss != null) {
                if (!DismissedTrackRegistry.isDismissed(itemToDismiss.song)) {
                    DismissedTrackRegistry.recordDismissal(itemToDismiss)
                }
                VelvetApp.eventRecorderOrNull()?.recordQueueRemoved(
                    song = itemToDismiss.song,
                    wasModelRecommended = itemToDismiss.isSmartRecommended,
                )
            }
            if (removingCurrent && outgoing != null) {
                VelvetApp.eventRecorderOrNull()?.onExplicitTrackAdvance(
                    outgoingSong = outgoing,
                    nextSong = queueManager.current,
                    positionMs = outgoingPos,
                    durationMs = outgoingDur,
                    repeatModeLabel = currentRepeatLabel(),
                    transitionReason = "QUEUE_REMOVE_CURRENT",
                )
            }
            syncQueueState()
            syncToExoPlayer()
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        }
    }

    /**
     * Reorders an item identified by [qid] to [newPosition] within its own section (userQueue or upNext).
     * Respects [isQueueLocked].
     */
    fun reorder(qid: String, newPosition: Int): Boolean {
        if (isQueueLocked) return false
        val moved = queueManager.reorder(qid, newPosition, isLocked = isQueueLocked)
        if (moved) {
            syncQueueState()
            syncToExoPlayer()
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        }
        return moved
    }

    /** Jump to a specific queue item by qid. */
    fun jumpToQid(qid: String) {
        controller?.let { reconcileFromPlayer(it, source = "before_jump_to_qid", force = true) }
        val outgoing = current
        val outgoingPos = controller?.currentPosition ?: savedInitialPositionMs
        val outgoingDur = durationMs
        recordCurrentPlaybackEnd(endReason = null)
        val targetSong = queueManager.jumpToQid(qid) ?: return
        VelvetApp.eventRecorderOrNull()?.onExplicitTrackAdvance(
            outgoingSong = outgoing,
            nextSong = targetSong,
            positionMs = outgoingPos,
            durationMs = outgoingDur,
            repeatModeLabel = currentRepeatLabel(),
            transitionReason = "JUMP_TO_QID",
        )
        syncQueueState()
        syncToExoPlayer()
        requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
    }

    fun togglePlay() = withController { c ->
        val nowMs = monoNowMs()
        val activeOpt = optimisticPlayState?.takeIf { nowMs < optimisticPlayUntilMs }
        val shouldPause = PlaybackControlSync.shouldPauseOnToggle(
            optimisticPlay = activeOpt,
            playWhenReady = c.playWhenReady,
            playbackState = c.playbackState,
            isPlaying = c.isPlaying,
            stateEnded = Player.STATE_ENDED,
            stateIdle = Player.STATE_IDLE,
        )
        if (shouldPause) {
            optimisticPlayState = false
            optimisticPlayUntilMs = nowMs + 450L
            playWhenReady = false
            isPlaying = false
            isBuffering = false
            c.pause()
            persistState()
        } else {
            optimisticPlayState = true
            optimisticPlayUntilMs = nowMs + 650L
            playWhenReady = true
            isPlaying = true
            if (c.mediaItemCount == 0 && current != null) {
                syncToExoPlayer(autoPlay = true, startPositionMs = savedInitialPositionMs)
            } else {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                if (c.playbackState == Player.STATE_ENDED) {
                    c.seekToDefaultPosition()
                    savedInitialPositionMs = 0L
                    pendingSeekTargetMs = 0L
                    pendingSeekUntilMs = nowMs + 800L
                }
                c.play()
            }
        }
    }

    fun startRadio(song: Song, attribution: PlaybackAttribution = PlaybackAttribution()) {
        radioSeedSong = song
        isRadioActive = true
        isArtistRadioActive = false
        currentPlaylistId = null
        currentPlaybackContext = null
        triggerRadioBanner(song.title)
        val radioSessionId = VelvetApp.eventRecorderOrNull()?.recordRadioStarted(
            seed = song,
            isArtistRadio = false,
            attribution = attribution,
        )
        activeRadioSessionId = radioSessionId
        VelvetApp.radioSessionManagerOrNull()?.startSession(
            anchor = song,
            mode = RecommendationMode.SONG_RADIO,
            sessionId = radioSessionId ?: UUID.randomUUID().toString(),
        )

        if (current?.id == song.id) {
            applySessionContract(freezeSessionContract(song, RecommendationMode.SONG_RADIO))
            com.velvet.app.playback.DismissedTrackRegistry.clear()
            queueManager.clearUpcoming(clearRemoved = true)
            syncQueueState()
            syncToExoPlayer(isRadio = true)
            requestRunwayRefill(RunwayTrigger.TRACK_CHANGE, seedId = song.id, force = true)
        } else {
            play(
                listOf(song),
                radio = true,
                isArtistRadio = false,
                attribution = attribution.copy(
                    mode = RecommendationMode.SONG_RADIO,
                    surface = if (attribution.surface != RecommendationSurface.OTHER) attribution.surface else RecommendationSurface.SONG_RADIO,
                    recommendationSessionId = radioSessionId ?: attribution.recommendationSessionId,
                ),
            )
        }
    }

    fun startArtistRadio(seed: Song, attribution: PlaybackAttribution = PlaybackAttribution()) {
        radioSeedSong = seed
        isRadioActive = true
        isArtistRadioActive = true
        currentPlaylistId = null
        currentPlaybackContext = null
        triggerRadioBanner("${seed.artist} Radio")
        val radioSessionId = VelvetApp.eventRecorderOrNull()?.recordRadioStarted(
            seed = seed,
            isArtistRadio = true,
            attribution = attribution,
        )
        activeRadioSessionId = radioSessionId
        VelvetApp.radioSessionManagerOrNull()?.startSession(
            anchor = seed,
            mode = RecommendationMode.ARTIST_RADIO,
            sessionId = radioSessionId ?: UUID.randomUUID().toString(),
            selectedArtistId = seed.artist,
        )
        play(
            listOf(seed),
            radio = true,
            isArtistRadio = true,
            attribution = attribution.copy(
                mode = RecommendationMode.ARTIST_RADIO,
                surface = if (attribution.surface != RecommendationSurface.OTHER) attribution.surface else RecommendationSurface.ARTIST_RADIO,
                recommendationSessionId = radioSessionId ?: attribution.recommendationSessionId,
            ),
        )
    }

    /**
     * Plays strictly verified similar studio tracks without treating playback as a Radio session.
     */
    fun playSimilarSongs(seed: Song, attribution: PlaybackAttribution = PlaybackAttribution()) {
        play(
            listOf(seed),
            radio = false,
            isArtistRadio = false,
            attribution = attribution.copy(
                mode = RecommendationMode.SIMILAR_SONGS,
            ),
        )
    }

    fun clearUpcoming() {
        DismissedTrackRegistry.clear()
        queueManager.clearUpcoming(clearRemoved = true)
        syncQueueState()
        syncToExoPlayer()
        requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
    }

    fun move(from: Int, to: Int) = withController { c ->
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount) c.moveMediaItem(from, to)
    }

    fun setHiRes(on: Boolean) {
        VelvetApp.library.setDataSaver(!on)
        StreamResolver.dataSaver = !on
        PlaybackService.reloadCurrent()
    }

    fun next() {
        nextTapCoalescer.tap()
    }

    /**
     * Swipe-initiated next-track advance that reports [AdvanceOutcome] back to the UI
     * once the coalesced advance/refill decision completes.
     */
    fun nextFromSwipe(onOutcome: (AdvanceOutcome) -> Unit) {
        swipeOutcomeCallback = onOutcome
        next()
    }

    private fun performNextAdvance(): AdvanceOutcome {
        PlaybackService.cancelCrossfadeNow("manual_next")
        val activeP = controller ?: PlaybackService.player
        activeP?.let { reconcileFromPlayer(it, source = "before_next", force = true) }
        val outgoing = current ?: queueManager.current
        val outgoingPos = activeP?.currentPosition ?: savedInitialPositionMs
        val outgoingDur = durationMs
        val hasUpcoming = queueManager.userQueue.isNotEmpty() ||
            queueManager.upNext.isNotEmpty() ||
            (queueManager.repeatMode == RepeatMode.ALL && queueManager.sourceList.isNotEmpty())

        if (hasUpcoming) {
            recordCurrentPlaybackEnd(endReason = null)
            val nextSong = queueManager.advance(manual = true)
            VelvetApp.eventRecorderOrNull()?.onExplicitTrackAdvance(
                outgoingSong = outgoing,
                nextSong = nextSong,
                positionMs = outgoingPos,
                durationMs = outgoingDur,
                repeatModeLabel = currentRepeatLabel(),
                transitionReason = "MANUAL_NEXT",
            )
            if (nextSong != null) {
                syncQueueState()
                syncToExoPlayer()
                requestRunwayRefill(RunwayTrigger.MANUAL_NEXT)
                return AdvanceOutcome.ADVANCED
            }
        }

        val seed = outgoing ?: queueManager.history.lastOrNull() ?: return AdvanceOutcome.NOTHING_TO_PLAY
        val canAutoplay = VelvetApp.library.data.value.autoplay || isRadioActive
        if (canAutoplay) {
            if (!isAutoplayLoading) {
                appContext?.let {
                    runCatching { Toast.makeText(it, "Finding similar songs...", Toast.LENGTH_SHORT).show() }
                }
            }
            requestRunwayRefill(
                trigger = RunwayTrigger.MANUAL_NEXT,
                seedId = seed.id,
                autoPlayNext = true,
                force = true,
            )
            return AdvanceOutcome.REFILL_STARTED
        } else {
            appContext?.let {
                runCatching { Toast.makeText(it, "No next track in queue", Toast.LENGTH_SHORT).show() }
            }
            return AdvanceOutcome.NOTHING_TO_PLAY
        }
    }

    /**
     * Exact ytm-rs rule (`self.ended = true; self.top_up()`):
     * Called by PlaybackService when the final track ends or fails with no next item in ExoPlayer.
     * Fetches the next radio/autoplay batch and immediately resumes playback once tracks arrive.
     */
    fun onQueueExhaustedAutoplay(seedSong: Song?) {
        val canAutoplay = VelvetApp.library.data.value.autoplay || isRadioActive
        if (!canAutoplay) return
        val seed = seedSong ?: queueManager.current ?: queueManager.history.lastOrNull() ?: return
        requestRunwayRefill(
            trigger = RunwayTrigger.MANUAL_NEXT,
            seedId = seed.id,
            autoPlayNext = true,
            force = true,
        )
    }

    fun onAutoplayToggledOn() {
        queueManager.setAutoplay(true)
        if (activeSessionContract == null) {
            (current ?: queueManager.current)?.let { seed ->
                applySessionContract(freezeSessionContract(seed, RecommendationMode.AUTOPLAY_REFILL))
            }
        }
        requestRunwayRefill(RunwayTrigger.AUTOPLAY_TOGGLED)
    }

    fun onAutoplayToggledOff() {
        queueManager.setAutoplay(false)
        if (isRadioActive) return
        isAutoplayLoading = false
        refillStallStartedAtMs = null
        refillStallAnchorId = null
        val removed = queueManager.clearAutoSuggestedUpcoming()
        if (removed > 0) {
            syncQueueState()
            syncToExoPlayer()
        }
    }

    fun onNetworkRegained() {
        requestRunwayRefill(
            trigger = RunwayTrigger.NETWORK_REGAINED,
            force = queueManager.upNext.size < RunwayPolicy.URGENT_BELOW,
        )
    }

    private fun buildRefillSnapshot(): QueueRefillSnapshot {
        val libData = VelvetApp.library.data.value
        val st = queueManager.state
        val ver = queueManager.queueVersion
        val activeSong = st.current?.song ?: current
        val (preferredLanguages, allowMixed) = frozenLanguagePolicy(
            fallback = mapLanguagesToIso(libData.musicLanguages),
            fallbackAllowMixed = libData.allowMixedLanguagesInAutoplay,
        )
        return QueueRefillSnapshot(
            currentSong = activeSong,
            upcomingSongs = st.upNext.map { it.song },
            userQueueSongs = st.userQueue.map { it.song },
            historySongs = st.history.map { it.song },
            queueVersion = ver,
            repeatMode = st.repeatMode,
            isAutoplayEnabled = libData.autoplay,
            isRadioActive = isRadioActive,
            isArtistRadioActive = isArtistRadioActive,
            radioSeedSong = radioSeedSong,
            radioSessionId = activeRadioSessionId,
            sessionContract = activeSessionContract,
            preferredLanguageIds = preferredLanguages,
            allowMixedLanguages = allowMixed,
            artistLanguageMap = libData.artistLanguageMap,
            fallbackAnchorPool = st.history
                .asReversed()
                .map { it.song }
                .distinctBy { it.id }
                .filterNot { it.id == activeSong?.id }
                .take(10),
            seedSongsOverride = if (isRadioActive || libData.autoplay) {
                val anchor = radioSeedSong ?: activeSong
                if (anchor != null) VelvetApp.radioSessionManagerOrNull()?.evolvedSeedSongs(anchor).orEmpty() else emptyList()
            } else emptyList(),
            randomSeed = if (!isArtistRadioActive) (ver * 1_000_003L) xor (activeSong?.id?.hashCode()?.toLong() ?: 0L) else null,
            sessionSkippedArtistCounts = VelvetApp.radioSessionManagerOrNull()?.sessionSkippedArtistCounts().orEmpty(),
            sessionSkippedGenreCounts = VelvetApp.radioSessionManagerOrNull()?.sessionSkippedGenreCounts().orEmpty(),
        )
    }

    private fun mapLanguagesToIso(languages: List<String>): Set<String> =
        com.velvet.app.data.LanguageLocaleConfig.mapLanguagesToIso(languages)

    private fun currentFeatureRepository(): com.velvet.app.recommendation.features.TrackFeatureRepository =
        runCatching { VelvetApp.trackFeatureRepository }.getOrNull()
            ?: com.velvet.app.recommendation.features.TrackFeatureRepository()

    private fun currentArtistLanguageMap(): Map<String, com.velvet.app.recommendation.vibe.ArtistLanguageProfile> =
        runCatching { VelvetApp.library.data.value.artistLanguageMap }.getOrDefault(emptyMap())

    private fun freezeSessionContract(seed: Song, mode: RecommendationMode): SessionContract {
        val contract = SessionConsistency.buildContract(
            seed = seed,
            mode = mode,
            featureRepository = currentFeatureRepository(),
            artistLanguageMap = currentArtistLanguageMap(),
        )
        val sessionId = activeRadioSessionId
        return if (isRadioActive && sessionId != null) {
            contract.copy(sessionId = sessionId)
        } else contract
    }

    private fun applySessionContract(contract: SessionContract?) {
        activeSessionContract = contract
        queueManager.setSessionContract(contract, currentFeatureRepository(), currentArtistLanguageMap())
    }

    private fun frozenLanguagePolicy(fallback: Set<String>, fallbackAllowMixed: Boolean): Pair<Set<String>, Boolean> {
        val contract = activeSessionContract
        if (contract != null && contract.languageIds.isNotEmpty()) {
            return contract.languageIds to false
        }
        return fallback to fallbackAllowMixed
    }

    private fun filterGeneratedCandidates(candidates: List<Song>, seed: Song): List<Song> {
        val window = listOfNotNull(current, queueManager.current) +
            queueManager.history +
            queueManager.upNext.map { it.song } +
            queueManager.userQueue.map { it.song }
        val consistent = QueueConsistencyGate.filter(candidates, window)
        val contract = activeSessionContract ?: return consistent
        return SessionConsistency.filter(
            candidates = consistent,
            contract = contract,
            featureRepository = currentFeatureRepository(),
            artistLanguageMap = currentArtistLanguageMap(),
        ).filterNot { RecordingIdentityResolver.isSameCompositionTitle(seed, it) }
    }

    internal fun computeInstantAutoplayMatches(
        seed: Song,
        libData: com.velvet.app.data.LibraryData,
        activeSongs: List<Song>,
        featureRepository: com.velvet.app.recommendation.features.TrackFeatureRepository,
        allowArtistHeavy: Boolean,
        cachedRelated: List<Song> = emptyList(),
        limit: Int = 6,
        sessionContract: SessionContract? = null,
    ): List<Song> {
        val activeIds = buildSet {
            add(seed.id)
            activeSongs.forEach { add(it.id) }
        }
        val activeRecIds = buildSet {
            add(com.velvet.app.recommendation.identity.RecordingIdentityResolver.resolve(seed).canonicalRecordingId)
            add(com.velvet.app.playback.SongIdentity.canonicalGroupId(seed))
            for (s in activeSongs) {
                add(com.velvet.app.recommendation.identity.RecordingIdentityResolver.resolve(s).canonicalRecordingId)
                add(com.velvet.app.playback.SongIdentity.canonicalGroupId(s))
            }
        }
        val libraryPool = (libData.liked + libData.recent + libData.playlists.flatMap { it.songs })
            .distinctBy { it.id }
        val extraPool = (cachedRelated + libraryPool).distinctBy { it.id }
        val effectiveContract = sessionContract ?: activeSessionContract
        val (languages, allowMixed) = if (effectiveContract != null && effectiveContract.languageIds.isNotEmpty()) {
            effectiveContract.languageIds to false
        } else {
            mapLanguagesToIso(libData.musicLanguages) to libData.allowMixedLanguagesInAutoplay
        }
        val matches = com.velvet.app.recommendation.candidates.InstantTrackCatalog.matchSimilar(
            seed = seed,
            extraPool = extraPool,
            excludedIds = activeIds,
            excludedRecIds = activeRecIds,
            preferredLanguageIds = languages,
            featureRepository = featureRepository,
            allowArtistHeavy = allowArtistHeavy,
            limit = limit,
            allowMixedLanguages = allowMixed,
            artistLanguageMap = libData.artistLanguageMap,
            recentSessionSongs = activeSongs + queueManager.history.takeLast(50),
        )
        return if (effectiveContract == null) {
            matches
        } else {
            SessionConsistency.filter(matches, effectiveContract, featureRepository, libData.artistLanguageMap)
        }
    }

    /**
     * Schedules off-main preparation of verified matches for [seed] in [RunwayController]
     * so Main thread reads only precomputed RAM results.
     */
    private fun scheduleBackgroundSeedPrep(seed: Song) {
        val runway = VelvetApp.runwayControllerOrNull() ?: return
        val st = queueManager.state
        val activeIds = buildSet {
            add(seed.id)
            st.current?.song?.id?.let(::add)
            st.upNext.forEach { add(it.song.id) }
            st.userQueue.forEach { add(it.song.id) }
            st.history.forEach { add(it.song.id) }
        }
        val libData = VelvetApp.library.data.value
        val (langIds, allowMixed) = frozenLanguagePolicy(
            fallback = mapLanguagesToIso(libData.musicLanguages),
            fallbackAllowMixed = libData.allowMixedLanguagesInAutoplay,
        )
        runway.prepareSeedInBackground(
            seed = seed,
            libraryDataProvider = { VelvetApp.library.data.value },
            excludedIdsProvider = { activeIds },
            preferredLanguageIds = langIds,
            allowArtistHeavy = isArtistRadioActive,
            extraPoolProvider = { StreamResolver.peekRelated(seed.id).orEmpty() },
            allowMixedLanguages = allowMixed,
            artistLanguageMap = libData.artistLanguageMap,
        )
    }

    /**
     * O(1) main-thread read of background-prepared seed matches. Never scans the library
     * or parses recording identities synchronously on Main thread.
     */
    private fun takePreparedInstantSeed(seed: Song): Boolean {
        val runway = VelvetApp.runwayControllerOrNull() ?: return false
        val activeIds = buildSet {
            current?.id?.let(::add)
            queueManager.current?.id?.let(::add)
            queueManager.upNext.forEach { add(it.song.id) }
            queueManager.userQueue.forEach { add(it.song.id) }
            queueManager.history.forEach { add(it.id) }
        }
        val prepared = runway.takePreparedInstant(
            seedId = seed.id,
            excludedIds = activeIds,
            dismissedFilter = { DismissedTrackRegistry.isDismissed(it) },
            limit = 6,
        )
        val accepted = filterGeneratedCandidates(prepared, seed)
        if (accepted.isEmpty()) {
            scheduleBackgroundSeedPrep(seed)
            return false
        }
        queueManager.appendAutoplay(accepted)
        return true
    }

    // Exact ytm-rs / vivi-music endless queue state (direct YouTube Music /next + continuation)
    private var endlessRefillJob: kotlinx.coroutines.Job? = null
    private var endlessSeedId: String? = null
    private var endlessContinuationToken: String? = null
    private var endlessRefillInFlightForSeed: String? = null

    fun requestRunwayRefill(
        trigger: RunwayTrigger,
        seedId: String? = null,
        autoPlayNext: Boolean = false,
        force: Boolean = false,
    ) {
        val currentSong = current ?: queueManager.current ?: queueManager.history.lastOrNull() ?: return
        val targetSeed = if (seedId != null) {
            queueManager.upNext.find { it.song.id == seedId }?.song
                ?: queueManager.userQueue.find { it.song.id == seedId }?.song
                ?: queueManager.history.find { it.id == seedId }
                ?: currentSong
        } else currentSong

        val isAutoplayEnabled = VelvetApp.library.data.value.autoplay || isRadioActive
        if (!isAutoplayEnabled) {
            isAutoplayLoading = false
            return
        }

        // Keep upNext generously filled (at least 15 upcoming tracks at all times)
        val minUpcomingTarget = 15
        if (queueManager.upNext.size >= minUpcomingTarget && !autoPlayNext && !force) {
            isAutoplayLoading = false
            return
        }

        // Avoid duplicate concurrent /next calls for the same seed unless forced
        if (!force && endlessRefillJob?.isActive == true && endlessRefillInFlightForSeed == targetSeed.id) {
            return
        }

        isAutoplayLoading = queueManager.upNext.isEmpty() && queueManager.userQueue.isEmpty()
        val isNewSeed = endlessSeedId != targetSeed.id
        if (isNewSeed) {
            endlessSeedId = targetSeed.id
            endlessContinuationToken = null
        }
        val tokenToUse = if (force && !isNewSeed) endlessContinuationToken else if (isNewSeed) null else endlessContinuationToken

        endlessRefillJob?.cancel()
        endlessRefillInFlightForSeed = targetSeed.id
        endlessRefillJob = runwayBgScope.launch {
            try {
                // If seed is a native JioSaavn id (`js_<id>`), resolve a related seed via JioSaavn/YTM search
                val isSaavnSeed = com.velvet.app.data.JioSaavnSource.isJioSaavnId(targetSeed.id)
                val radioVideoId = if (isSaavnSeed) {
                    val saavnRelated = runCatching {
                        com.velvet.app.data.JioSaavnSource.searchSongs(
                            "${targetSeed.artist.substringBefore(',')} ${targetSeed.title}".trim(),
                            limit = 20,
                        )
                    }.getOrDefault(emptyList())
                    if (saavnRelated.size >= 4) {
                        val nextToken: String? = null
                        withContext(Dispatchers.Main) {
                            val existingIds = buildSet {
                                current?.id?.let(::add)
                                queueManager.current?.id?.let(::add)
                                queueManager.upNext.forEach { add(it.song.id) }
                                queueManager.userQueue.forEach { add(it.song.id) }
                                queueManager.history.takeLast(12).forEach { add(it.id) }
                            }
                            val fresh = saavnRelated.filter { it.id !in existingIds && !DismissedTrackRegistry.isDismissed(it) }.distinctBy { it.id }.take(20)
                            if (fresh.isNotEmpty()) {
                                val wasEmpty = queueManager.upNext.isEmpty() && queueManager.userQueue.isEmpty()
                                queueManager.appendAutoplay(fresh)
                                if (autoPlayNext && wasEmpty) {
                                    recordCurrentPlaybackEnd(endReason = null)
                                    queueManager.advance(manual = true)
                                }
                                syncQueueState()
                                syncToExoPlayer()
                                android.util.Log.i("EndlessQueue", "JioSaavn appended ${fresh.size} tracks (total upNext=${queueManager.upNext.size})")
                            }
                            isAutoplayLoading = false
                            endlessRefillInFlightForSeed = null
                        }
                        return@launch
                    }
                    null
                } else {
                    targetSeed.id
                }
                if (radioVideoId == null) {
                    withContext(Dispatchers.Main) {
                        isAutoplayLoading = false
                        endlessRefillInFlightForSeed = null
                    }
                    return@launch
                }
                // Direct ytm-rs / vivi-music pattern: one single /next call returns 40-50 ordered audio tracks + continuation
                var page = runCatching {
                    com.velvet.app.data.YouTubeMusicInnertube.fetchNextRadioPage(
                        videoId = radioVideoId,
                        continuationToken = tokenToUse,
                        relaxed = true,
                    )
                }.getOrNull()

                // If continuation page returned empty, start a fresh RDAMVM radio page from the last upcoming song (or current seed)
                if (page == null || page.songs.isEmpty()) {
                    val freshSeedId = queueManager.upNext.lastOrNull()?.song?.id ?: targetSeed.id
                    page = runCatching {
                        com.velvet.app.data.YouTubeMusicInnertube.fetchNextRadioPage(
                            videoId = freshSeedId,
                            continuationToken = null,
                            relaxed = true,
                        )
                    }.getOrNull()
                }

                // Snapshot existing IDs so we can detect duplicate-heavy /next panels and rotate seeds off-main
                val existingIdsSnapshot = withContext(Dispatchers.Main) {
                    buildSet {
                        current?.id?.let(::add)
                        queueManager.current?.id?.let(::add)
                        queueManager.upNext.forEach { add(it.song.id) }
                        queueManager.userQueue.forEach { add(it.song.id) }
                        queueManager.history.takeLast(12).forEach { add(it.id) }
                    }
                }
                val tailSeedId = withContext(Dispatchers.Main) {
                    queueManager.upNext.lastOrNull()?.song?.id
                }

                // Final fallback if /next returns empty: StreamResolver.related()
                var effectiveSeedId = targetSeed.id
                var rawSongs = page?.songs?.takeIf { it.isNotEmpty() }
                    ?: runCatching {
                        StreamResolver.related(targetSeed.id, seedHint = targetSeed)
                    }.getOrDefault(emptyList())

                var nextToken = page?.continuationToken
                val initialFreshCount = rawSongs.count {
                    it.id.isNotBlank() && it.id !in existingIdsSnapshot && !DismissedTrackRegistry.isDismissed(it)
                }
                // Rotate to the tail track's fresh /next radio panel when the current seed mostly returns duplicates
                val safeTailSeedId = tailSeedId
                if (com.velvet.app.playback.YtQueueEngine.shouldRotateSeed(
                        freshCount = initialFreshCount,
                        tailSeedId = safeTailSeedId,
                        currentSeedId = targetSeed.id,
                    ) && !safeTailSeedId.isNullOrBlank()
                ) {
                    val rotatedPage = runCatching {
                        com.velvet.app.data.YouTubeMusicInnertube.fetchNextRadioPage(
                            videoId = safeTailSeedId,
                            continuationToken = null,
                            relaxed = true,
                        )
                    }.getOrNull()
                    if (rotatedPage != null && rotatedPage.songs.isNotEmpty()) {
                        rawSongs = (rawSongs + rotatedPage.songs).distinctBy { it.id }
                        effectiveSeedId = safeTailSeedId
                        nextToken = rotatedPage.continuationToken
                    }
                }

                withContext(Dispatchers.Main) {
                    if (effectiveSeedId != targetSeed.id) {
                        endlessSeedId = effectiveSeedId
                        endlessContinuationToken = nextToken
                    } else if (endlessSeedId == targetSeed.id) {
                        endlessContinuationToken = nextToken
                    }
                    val existingIds = buildSet {
                        current?.id?.let(::add)
                        queueManager.current?.id?.let(::add)
                        queueManager.upNext.forEach { add(it.song.id) }
                        queueManager.userQueue.forEach { add(it.song.id) }
                        queueManager.history.takeLast(12).forEach { add(it.id) }
                    }
                    val fresh = rawSongs
                        .asSequence()
                        .filter { it.id.isNotBlank() && it.id !in existingIds }
                        .filterNot { DismissedTrackRegistry.isDismissed(it) }
                        .distinctBy { it.id }
                        .take(25)
                        .toList()

                    if (fresh.isNotEmpty()) {
                        val before = queueManager.upNext.size
                        val wasEmpty = queueManager.upNext.isEmpty() && queueManager.userQueue.isEmpty()
                        queueManager.appendAutoplay(fresh)
                        if (autoPlayNext && wasEmpty) {
                            recordCurrentPlaybackEnd(endReason = null)
                            queueManager.advance(manual = true)
                        }
                        syncQueueState()
                        syncToExoPlayer()
                        android.util.Log.i(
                            "EndlessQueue",
                            "Appended ${queueManager.upNext.size - before} tracks (total upNext=${queueManager.upNext.size}, hasCont=${!nextToken.isNullOrBlank()})",
                        )
                    } else {
                        android.util.Log.w("EndlessQueue", "No fresh tracks returned for seed=${targetSeed.id} (raw=${rawSongs.size})")
                    }
                    isAutoplayLoading = false
                    refillStallStartedAtMs = null
                    refillStallAnchorId = null
                    endlessRefillInFlightForSeed = null
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("EndlessQueue", "Refill failed for seed=${targetSeed.id}", e)
                withContext(Dispatchers.Main) {
                    isAutoplayLoading = false
                    endlessRefillInFlightForSeed = null
                }
            }
        }
    }

    private fun handleRefillDecision(
        decision: RefillDecision,
        targetSeed: Song,
        seedId: String?,
        autoPlayNext: Boolean,
    ) {
        val activeCurrentId = current?.id ?: queueManager.current?.id
        if (seedId == null && activeCurrentId != null && activeCurrentId != targetSeed.id) {
            isAutoplayLoading = false
            refillStallStartedAtMs = null
            refillStallAnchorId = null
            return
        }

        val candidateSongs = when (decision) {
            is RefillDecision.AppendSongs -> decision.songs
            else -> emptyList()
        }
        val existingIds = buildSet {
            current?.id?.let(::add)
            queueManager.current?.id?.let(::add)
            queueManager.upNext.forEach { add(it.song.id) }
            queueManager.userQueue.forEach { add(it.song.id) }
        }
        val isDirectOrder = decision is RefillDecision.AppendSongs && decision.isDirectProviderOrder
        val filtered = if (isDirectOrder) {
            candidateSongs.filter {
                it.id !in existingIds && !DismissedTrackRegistry.isDismissed(it)
            }
        } else {
            filterGeneratedCandidates(candidateSongs, targetSeed).filter {
                it.id !in existingIds && !DismissedTrackRegistry.isDismissed(it)
            }
        }
        var committedAppendedCount = 0
        if (filtered.isNotEmpty()) {
            if (decision is RefillDecision.AppendSongs) {
                VelvetApp.eventRecorderOrNull()?.registerAutoplayCandidates(
                    requestId = decision.requestId,
                    candidates = filtered,
                    mode = decision.mode,
                )
            }
            runwayBgScope.launch {
                com.velvet.app.recommendation.candidates.InstantTrackCatalog.seed(filtered)
            }
            val shouldPlayNow = (autoPlayNext ||
                (decision is RefillDecision.AppendSongs && decision.replaceUpcomingIfEmptyAndPlayNext)) &&
                queueManager.upNext.isEmpty() &&
                queueManager.userQueue.isEmpty()
            if (shouldPlayNow) {
                var actualAdded = 0
                if (queueManager.current != null) {
                    recordCurrentPlaybackEnd(endReason = null)
                    val beforeAppend = queueManager.upNext.size
                    queueManager.appendAutoplay(filtered)
                    actualAdded = (queueManager.upNext.size - beforeAppend).coerceAtLeast(0)
                    val advanced = queueManager.advance(manual = true)
                    if (advanced == null) {
                        queueManager.start(filtered, 0, false)
                        actualAdded = filtered.size
                    }
                } else {
                    queueManager.start(filtered, 0, false)
                    actualAdded = filtered.size
                }
                committedAppendedCount = actualAdded
                if (decision is RefillDecision.AppendSongs) {
                    com.velvet.app.diagnostics.QueueHealthMonitor.updateFunnelAppended(
                        requestId = decision.requestId,
                        actualAppended = actualAdded,
                        queueAheadAfter = queueManager.upNext.size,
                    )
                }
                syncQueueState()
                syncToExoPlayer()
            } else {
                val beforeAppend = queueManager.upNext.size
                queueManager.appendAutoplay(filtered)
                val actualAdded = (queueManager.upNext.size - beforeAppend).coerceAtLeast(0)
                committedAppendedCount = actualAdded
                if (decision is RefillDecision.AppendSongs) {
                    com.velvet.app.diagnostics.QueueHealthMonitor.updateFunnelAppended(
                        requestId = decision.requestId,
                        actualAppended = actualAdded,
                        queueAheadAfter = queueManager.upNext.size,
                    )
                }
                syncQueueState()
                syncToExoPlayer()
            }
        } else if (decision is RefillDecision.SafeEmpty) {
            com.velvet.app.diagnostics.DiagnosticsLogger.i(
                "Autoplay",
                "SafeEmpty(${decision.status}): ${decision.reason}",
            )
            if (autoPlayNext && queueManager.upNext.isEmpty() && queueManager.userQueue.isEmpty()) {
                appContext?.let {
                    runCatching { Toast.makeText(it, "No similar tracks found for this song", Toast.LENGTH_SHORT).show() }
                }
            }
        } else if (autoPlayNext && queueManager.upNext.isEmpty() && queueManager.userQueue.isEmpty()) {
            appContext?.let {
                runCatching { Toast.makeText(it, "No similar tracks available right now", Toast.LENGTH_SHORT).show() }
            }
        }
        val stallStart = refillStallStartedAtMs
        val stallAnchor = refillStallAnchorId
        refillStallStartedAtMs = null
        refillStallAnchorId = null
        if (stallStart != null) {
            val waitMs = (monoNowMs() - stallStart).coerceAtLeast(0L)
            if (waitMs >= 100L || decision !is RefillDecision.AppendSongs || committedAppendedCount == 0) {
                com.velvet.app.diagnostics.QueueHealthMonitor.recordRefillStall(
                    anchorId = stallAnchor ?: targetSeed.id,
                    anchorTitle = targetSeed.title,
                    waitMs = waitMs,
                    detail = "decision=${decision::class.simpleName} appended=$committedAppendedCount aheadAfter=${queueManager.upNext.size}",
                )
            }
        }
        isAutoplayLoading = false
    }

    fun checkAndExtendAutoplay(seedId: String? = null, autoPlayNext: Boolean = false, force: Boolean = false) {
        requestRunwayRefill(
            trigger = if (force) RunwayTrigger.MANUAL_RETRY else RunwayTrigger.QUEUE_MUTATION,
            seedId = seedId,
            autoPlayNext = autoPlayNext,
            force = force,
        )
    }

    fun previous() {
        val activeP = controller ?: PlaybackService.player
        if (activeP != null) {
            runPreviousWithPlayer(activeP)
        } else {
            withController { c -> runPreviousWithPlayer(c) }
        }
    }

    /**
     * Swipe-initiated previous-track action that reports [AdvanceOutcome] back to the UI
     * so replaying the current track (>3s) snaps the card back cleanly instead of waiting.
     */
    fun previousFromSwipe(onOutcome: (AdvanceOutcome) -> Unit) {
        val activeP = controller ?: PlaybackService.player
        if (activeP != null) {
            onOutcome(runPreviousWithPlayer(activeP))
        } else {
            withController { c -> onOutcome(runPreviousWithPlayer(c)) }
        }
    }

    private var lastPreviousTapAtMs: Long = 0L

    private fun runPreviousWithPlayer(p: androidx.media3.common.Player): AdvanceOutcome {
        PlaybackService.cancelCrossfadeNow("manual_previous")
        reconcileFromPlayer(p, source = "before_previous", force = true)
        val nowMs = monoNowMs()
        val isQuickSecondTap = (nowMs - lastPreviousTapAtMs) in 1L..1_500L
        lastPreviousTapAtMs = nowMs
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = durationMs
        val outgoing = current
        val hasHistory = queueManager.history.isNotEmpty()
        if (pos > 3000L && !isQuickSecondTap) {
            outgoing?.let {
                VelvetApp.eventRecorderOrNull()?.onManualReplayCurrent(it, pos, dur, currentRepeatLabel())
            }
            savedInitialPositionMs = 0L
            pendingSeekTargetMs = 0L
            pendingSeekUntilMs = nowMs + 900L
            p.seekTo(0)
            return AdvanceOutcome.REPLAYED_CURRENT
        } else {
            val effectivePos = if (isQuickSecondTap && hasHistory) 0L else pos
            val prevSong = queueManager.previous(effectivePos)
            if (prevSong != null) {
                VelvetApp.eventRecorderOrNull()?.onExplicitTrackAdvance(
                    outgoingSong = outgoing,
                    nextSong = prevSong,
                    positionMs = pos,
                    durationMs = dur,
                    repeatModeLabel = currentRepeatLabel(),
                    transitionReason = "MANUAL_PREVIOUS",
                )
                savedInitialPositionMs = 0L
                pendingSeekTargetMs = 0L
                pendingSeekUntilMs = nowMs + 900L
                syncQueueState()
                syncToExoPlayer()
                requestRunwayRefill(RunwayTrigger.TRACK_CHANGE)
                return AdvanceOutcome.ADVANCED
            } else {
                outgoing?.let {
                    VelvetApp.eventRecorderOrNull()?.onManualReplayCurrent(it, pos, dur, currentRepeatLabel())
                }
                savedInitialPositionMs = 0L
                pendingSeekTargetMs = 0L
                pendingSeekUntilMs = nowMs + 900L
                p.seekTo(0)
                return AdvanceOutcome.REPLAYED_CURRENT
            }
        }
    }

    fun seekTo(ms: Long) {
        val clampedMs = ms.coerceAtLeast(0L)
        val nowMs = monoNowMs()
        val prevPos = controller?.currentPosition ?: savedInitialPositionMs
        if (prevPos >= 30_000L && clampedMs < 3_000L) {
            current?.let {
                VelvetApp.eventRecorderOrNull()?.onManualReplayCurrent(it, prevPos, durationMs, currentRepeatLabel())
            }
        }
        savedInitialPositionMs = clampedMs
        pendingSeekTargetMs = clampedMs
        pendingSeekUntilMs = nowMs + 1_400L
        withController { c ->
            if (c.mediaItemCount == 0 && current != null) {
                syncToExoPlayer(autoPlay = isPlaying || playWhenReady, startPositionMs = clampedMs)
            } else {
                c.seekTo(clampedMs)
            }
            persistState()
        }
    }

    // Legacy compat shims — delegate to qid-based API
    fun jumpTo(i: Int) {
        val item = queue.getOrNull(i) ?: return
        if (item.qid == "current") return
        jumpToQid(item.qid)
    }

    fun removeAt(i: Int) {
        val item = queue.getOrNull(i) ?: return
        if (item.qid == "current") return
        removeItem(item.qid)
    }

    fun moveToTop(from: Int) {
        val item = queue.getOrNull(from) ?: return
        if (item.qid == "current") return
        moveToTop(item.qid)
    }

    fun cycleRepeat() {
        val targetMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> RepeatMode.ALL
            Player.REPEAT_MODE_ALL -> RepeatMode.ONE
            else -> RepeatMode.OFF
        }
        queueManager.setRepeatMode(targetMode)
        syncQueueState()
        syncToExoPlayer()
        if (targetMode != RepeatMode.ONE) {
            requestRunwayRefill(RunwayTrigger.QUEUE_MUTATION)
        }
    }

    fun positionMs(): Long {
        val c = controller
        val nowMs = monoNowMs()
        if (c != null) {
            val liveDur = c.duration
            if (liveDur > 0L && liveDur != durationMs) {
                durationMs = liveDur
            }
            val exoPlayIntended = c.playWhenReady && c.playbackState != Player.STATE_ENDED
            val activeOpt = optimisticPlayState?.takeIf { nowMs < optimisticPlayUntilMs }
            if (optimisticPlayState != null && (nowMs >= optimisticPlayUntilMs || exoPlayIntended == optimisticPlayState)) {
                optimisticPlayState = null
            }
            if (activeOpt == null) {
                val livePlaying = PlaybackControlSync.resolveDisplayedPlaying(
                    exoIsPlaying = c.isPlaying,
                    exoPlayWhenReady = c.playWhenReady,
                    exoPlaybackState = c.playbackState,
                    stateEnded = Player.STATE_ENDED,
                    stateBuffering = Player.STATE_BUFFERING,
                    optimisticPlay = null,
                )
                if (livePlaying != isPlaying) isPlaying = livePlaying
                playWhenReady = exoPlayIntended
                val liveBuffering = PlaybackControlSync.resolveDisplayedBuffering(
                    exoPlaybackState = c.playbackState,
                    stateBuffering = Player.STATE_BUFFERING,
                    displayedPlaying = livePlaying,
                    exoIsPlaying = c.isPlaying,
                )
                if (liveBuffering != isBuffering) isBuffering = liveBuffering
            }
        }
        val sync = PlaybackControlSync.reconcilePositionMs(
            rawPosMs = c?.currentPosition,
            pendingSeekMs = pendingSeekTargetMs,
            pendingUntilMs = pendingSeekUntilMs,
            nowMs = nowMs,
            savedPosMs = savedInitialPositionMs,
            hasMediaItems = (c?.mediaItemCount ?: 0) > 0,
            isPlayActive = (c?.isPlaying == true) || (c?.playWhenReady == true && c.playbackState != Player.STATE_ENDED),
        )
        if (sync.clearPendingSeek) pendingSeekTargetMs = null
        savedInitialPositionMs = sync.savedPositionMs
        return sync.positionMs
    }
}
