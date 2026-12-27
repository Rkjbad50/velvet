package com.velvet.app.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.velvet.app.R
import com.velvet.app.VelvetApp
import com.velvet.app.data.StreamResolver
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.diagnostics.LastErrorTracker
import com.velvet.app.data.isDuplicateOf
import com.velvet.app.data.isValidVideoId
import com.velvet.app.ui.MainActivity
import com.velvet.app.ui.PlayerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

const val ACTION_TOGGLE_LIKE = "com.velvet.app.ACTION_TOGGLE_LIKE"

/**
 * The invisible "backend": an ExoPlayer that keeps playing with the screen off, exposed
 * through a MediaSession so the notification, lock screen and headphones can control it.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var exo: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private val audioFxScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private val prewarmJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val prewarmDone = java.util.Collections.synchronizedSet(
        java.util.LinkedHashSet<String>(),
    )

    private fun markPrewarmDone(videoId: String) {
        synchronized(prewarmDone) {
            prewarmDone.add(videoId)
            if (prewarmDone.size > 300) {
                prewarmDone.remove(prewarmDone.iterator().next())
            }
        }
    }
    private lateinit var mediaCacheDataSourceFactory: CacheDataSource.Factory
    private lateinit var sharedMediaSourceFactory: DefaultMediaSourceFactory
    private val requestNumber = AtomicLong()

    // Clean ytm-rs style Crossfade state: permanent primary `exo` (never swaps MediaSession.player!)
    // + lightweight lazy outgoing tail deck (`fadeOutPlayer`, handleAudioFocus = false).
    @Volatile private var crossfadeSeconds: Int = 0
    @Volatile private var crossfadeStyle: CrossfadeStyle = CrossfadeStyle.SMOOTH
    private var fadeOutPlayer: ExoPlayer? = null
    private var crossfadeWatchJob: Job? = null
    private var crossfadeRampJob: Job? = null
    private var crossfadeArmedForMediaId: String? = null
    @Volatile private var crossfadeActive: Boolean = false

    private var failuresInARow = 0
    private var announcedSessionId = C.AUDIO_SESSION_ID_UNSET
    private val healingLadder = PlaybackHealingLadder()
    private var uhqUpscaler = UhqUpscalerProcessor()
    private var tailUhqUpscaler: UhqUpscalerProcessor? = null
    @Volatile private var gaplessEnabled: Boolean = true
    private var gaplessPauseJob: Job? = null
    private var transientRetryJob: Job? = null
    private var playbackGeneration: Long = 0L
    private var lastCustomLayoutSongId: String? = null
    private var lastCustomLayoutLiked: Boolean? = null
    private val serviceCheckpointScheduler = PlaybackCheckpointScheduler(
        scope = scope,
        debounceMs = 300L,
        periodicIntervalMs = 15_000L,
        mainDispatcher = Dispatchers.Main.immediate,
        ioDispatcher = Dispatchers.IO,
        snapshotProvider = { buildCurrentPersistedStateOrNull() },
        onPersist = { state -> PlaybackStateManager.saveToDirectory(filesDir, state) },
    )

    /** Bumped whenever the queue is replaced. */
    private var queueGeneration = 0

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_velvet_mono) },
        )

        // The stream is resolved first, so the cache key names the exact audio file (rendition);
        // downloaded songs come back as file:// and skip the streaming cache entirely.
        // The app's OkHttp client keeps warm HTTP/2 connections to googlevideo.
        val cached = CacheDataSource.Factory()
            .setCache(cache(this))
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(VelvetApp.http))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        mediaCacheDataSourceFactory = cached
        val routed = DefaultDataSource.Factory(this, cached)
        val resolving = ResolvingDataSource.Factory(routed) { spec -> resolve(spec) }
        val mediaSourceFactory = DefaultMediaSourceFactory(resolving)
        sharedMediaSourceFactory = mediaSourceFactory
        val (initialDeck, initialUhq) = buildDeckPlayer(mediaSourceFactory)
        uhqUpscaler = initialUhq
        exo = initialDeck
        exo.addListener(listener)
        if (SleepTimer.state.value is SleepTimer.State.EndOfSong) {
            exo.pauseAtEndOfMediaItems = true
        }
        player = exo
        serviceInstance = this
        onAudioSession(exo.audioSessionId)
        scope.launch {
            VelvetApp.library.data.map { it.eq }.distinctUntilChanged().collect { eq ->
                val mode = UhqUpscalerProcessor.Mode.fromId(eq.uhqMode)
                uhqUpscaler.mode = mode
                tailUhqUpscaler?.mode = mode
                crossfadeSeconds = eq.crossfadeSeconds.coerceIn(0, 12)
                crossfadeStyle = CrossfadeStyle.fromId(eq.crossfadeStyle)
                if (crossfadeSeconds == 0 && crossfadeActive) {
                    cancelCrossfade(restoreVolume = true)
                }
                audioFxScope.launch { AudioFx.apply(eq) }
            }
        }
        startCrossfadeWatcher()
        scope.launch {
            VelvetApp.library.data.map { it.gaplessPlayback }.distinctUntilChanged().collect { enabled ->
                gaplessEnabled = enabled
                if (enabled) prefetchUpcoming()
            }
        }
        scope.launch {
            VelvetApp.library.likedIds.collect {
                updateLikeButton()
            }
        }
        // the cache before rendition-keyed entries; its keys can't be trusted any more
        scope.launch(Dispatchers.IO) {
            val legacyMedia = File(cacheDir, "media")
            if (legacyMedia.exists()) legacyMedia.deleteRecursively()
        }

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, exo)
            .setCallback(callback)
            .setSessionActivity(openApp)
            .build()
        serviceCheckpointScheduler.startPeriodic { ::exo.isInitialized && exo.isPlaying }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        serviceCheckpointScheduler.stop()
        persistCurrentState()
        exo.pause()
        exo.stop()
        exo.clearMediaItems()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceCheckpointScheduler.stop()
        persistCurrentState()
        transientRetryJob?.cancel()
        transientRetryJob = null
        gaplessPauseJob?.cancel()
        gaplessPauseJob = null
        crossfadeWatchJob?.cancel()
        crossfadeWatchJob = null
        cancelCrossfade(restoreVolume = false)
        fadeOutPlayer?.release()
        fadeOutPlayer = null
        val destroyedSessionId = announcedSessionId
        scope.cancel()
        prewarmScope.cancel()
        prewarmJobs.clear()
        prewarmDone.clear()
        audioFxScope.cancel()
        CoroutineScope(Dispatchers.IO).launch { runCatching { AudioFx.releaseIfSession(destroyedSessionId) } }
        SleepTimer.cancel()
        announce(announcedSessionId, open = false)
        serviceInstance = null
        player = null
        if (::exo.isInitialized) {
            exo.release()
        }
        session?.release()
        session = null
        super.onDestroy()
    }

    private fun buildCurrentPersistedStateOrNull(): PersistedPlaybackState? {
        if (!::exo.isInitialized) return null
        val currentSong = exo.currentMediaItem?.toSong() ?: return null
        val rawState = PlayerConnection.queueManager.state
        val reconciled = QueueManager.reconcileTo(rawState, currentSong.id, currentSong).state
        val activeSong = reconciled.current?.song ?: currentSong
        return PersistedPlaybackState(
            song = activeSong,
            positionMs = exo.currentPosition.coerceAtLeast(0L),
            durationMs = exo.duration.coerceAtLeast(0L),
            upNext = reconciled.upNext.map { it.song },
            userQueue = reconciled.userQueue.map { it.song },
            history = reconciled.history.map { it.song },
            sourceList = reconciled.sourceList.map { it.song },
            playlistId = PlayerConnection.currentPlaylistId,
            isRadio = PlayerConnection.isRadioActive,
            isArtistRadio = PlayerConnection.isArtistRadioActive,
            radioSeedSong = PlayerConnection.radioSeedSong,
            sessionContract = PlayerConnection.activeSessionContract,
            shuffleMode = reconciled.shuffleMode,
            repeatMode = reconciled.repeatMode,
            removedSongIds = reconciled.removedSongIds,
            removedGroupIds = reconciled.removedGroupIds,
            removedRecordingIds = reconciled.removedRecordingIds,
        )
    }

    private fun persistCurrentState() {
        val snap = buildCurrentPersistedStateOrNull() ?: return
        PlaybackStateManager.saveToDirectory(filesDir, snap)
    }

    /** Effects and external equalizers follow the player's real audio session off the main thread. */
    private fun onAudioSession(sessionId: Int) {
        if (sessionId == announcedSessionId) return
        val prevSession = announcedSessionId
        announcedSessionId = sessionId
        announce(prevSession, open = false)
        if (sessionId != C.AUDIO_SESSION_ID_UNSET) {
            announce(sessionId, open = true)
            val initialEq = VelvetApp.library.data.value.eq
            audioFxScope.launch { AudioFx.attach(sessionId, initialEq) }
        } else {
            audioFxScope.launch { AudioFx.release() }
        }
    }

    // Lets system / third-party equalizers attach to our audio
    private fun announce(sessionId: Int, open: Boolean) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET) return
        val action = if (open) AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION else AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
        runCatching {
            sendBroadcast(
                Intent(action)
                    .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                    .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            )
        }
    }

    /** Runs on ExoPlayer's loader thread, so the blocking lookup is fine here. */
    private fun resolve(spec: DataSpec): DataSpec {
        if (spec.uri.scheme != SONG_SCHEME) return spec
        val id = spec.uri.lastPathSegment?.takeIf(::isValidVideoId) ?: throw IOException("Invalid song")

        VelvetApp.downloads.fileFor(id)?.let { return spec.buildUpon().setUri(Uri.fromFile(it)).build() }

        val stream = try {
            StreamResolver.resolve(id)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Couldn't load stream for $id", e)
        }
        // Keep UHQ Upscaler source-aware using the resolved stream bitrate
        Regex("""(\d+)\s*K""", RegexOption.IGNORE_CASE)
            .find(stream.quality)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?.let { kbps ->
                uhqUpscaler.sourceBitrateKbps = kbps
                tailUhqUpscaler?.sourceBitrateKbps = kbps
            }
        // Use POST [0x78, 0] only for NewPipe URLs; ANDROID_VR / VisionOS use plain HTTP GET (Vivi Music pattern)
        val sep = if ('?' in stream.url) "&" else "?"
        val builder = spec.buildUpon()
            .setUri(stream.url + sep + "rn=" + requestNumber.incrementAndGet())
            .setHttpRequestHeaders(spec.httpRequestHeaders + stream.headers)
            .setKey("$CACHE_KEY_VERSION:$id:${stream.rendition}")
        if (stream.clientId == "NEWPIPE") {
            builder
                .setHttpMethod(DataSpec.HTTP_METHOD_POST)
                .setHttpBody(POST_BODY)
        }
        return builder.build()
    }

    private fun toneRenderersFactory(
        uhq: UhqUpscalerProcessor,
    ): androidx.media3.exoplayer.DefaultRenderersFactory =
        object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink {
                return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput || uhq.mode != UhqUpscalerProcessor.Mode.OFF)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(uhq))
                    .build()
            }
        }

    private fun buildDeckPlayer(mediaSourceFactory: DefaultMediaSourceFactory): Pair<ExoPlayer, UhqUpscalerProcessor> {
        val deckUhq = UhqUpscalerProcessor().apply {
            mode = UhqUpscalerProcessor.Mode.fromId(VelvetApp.library.data.value.eq.uhqMode)
            sourceBitrateKbps = uhqUpscaler.sourceBitrateKbps
        }
        val p = ExoPlayer.Builder(this, toneRenderersFactory(deckUhq))
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(30_000, 90_000, 2_500, 5_000)
                    .setTargetBufferBytes(8 * 1024 * 1024)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .build()
        return p to deckUhq
    }

    private fun updateLikeButton(force: Boolean = false) {
        val sess = session ?: return
        val currentSong = exo.currentMediaItem?.toSong() ?: return
        val isLiked = currentSong.id in VelvetApp.library.likedIds.value
        if (!force && lastCustomLayoutSongId == currentSong.id && lastCustomLayoutLiked == isLiked) return
        lastCustomLayoutSongId = currentSong.id
        lastCustomLayoutLiked = isLiked
        val likeCommand = SessionCommand(ACTION_TOGGLE_LIKE, android.os.Bundle.EMPTY)
        val likeButton = CommandButton.Builder()
            .setSessionCommand(likeCommand)
            .setIconResId(if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
            .setDisplayName(if (isLiked) "Unlike" else "Like")
            .setEnabled(true)
            .build()
        sess.setCustomLayout(listOf(likeButton))
    }

    private val callback = object : MediaSession.Callback {
        override fun onConnect(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_TOGGLE_LIKE, android.os.Bundle.EMPTY))
                .build()

            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_STOP)
                .build()

            return MediaSession.ConnectionResult.accept(sessionCommands, playerCommands)
        }

        override fun onPostConnect(mediaSession: MediaSession, controller: MediaSession.ControllerInfo) {
            super.onPostConnect(mediaSession, controller)
            updateLikeButton(force = true)
        }

        override fun onCustomCommand(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: android.os.Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_TOGGLE_LIKE) {
                val currentSong = exo.currentMediaItem?.toSong()
                if (currentSong != null) {
                    scope.launch(Dispatchers.Main) {
                        VelvetApp.library.toggleLike(currentSong)
                        updateLikeButton()
                    }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(mediaSession, controller, customCommand, args)
        }

        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int,
        ): Int {
            when (playerCommand) {
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                    scope.launch(Dispatchers.Main) {
                        PlayerConnection.next()
                    }
                    return androidx.media3.session.SessionError.INFO_CANCELLED
                }
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                    scope.launch(Dispatchers.Main) {
                        PlayerConnection.previous()
                    }
                    return androidx.media3.session.SessionError.INFO_CANCELLED
                }
            }
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        // Items from controllers arrive without their URI: rebuild it from a validated media id
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.filter { isValidVideoId(it.mediaId) }
                .map { it.buildUpon().setUri(songUri(it.mediaId)).build() }
                .toMutableList()
        )
    }

    private val listener = object : Player.Listener {
        private var countedPlaylistStart: String? = null

        override fun onEvents(player: Player, events: Player.Events) {
            if (!player.isPlaying) return
            val start = player.currentMediaItem?.playlistStart() ?: return
            if (start.token == countedPlaylistStart) return
            countedPlaylistStart = start.token
            VelvetApp.library.recordPlaylistPlay(start.playlistId)
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) = onAudioSession(audioSessionId)

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem ?: return
            // Reset armed crossfade id when a new track arrives so repeating the same song crossfades again (C2)
            if (mediaItem.mediaId != crossfadeArmedForMediaId) {
                crossfadeArmedForMediaId = null
            }
            playbackGeneration++
            transientRetryJob?.cancel()
            transientRetryJob = null
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                queueGeneration++
            }
            val transitionName = when (reason) {
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> com.velvet.app.recommendation.events.EventRecorder.TRANSITION_AUTO
                Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> com.velvet.app.recommendation.events.EventRecorder.TRANSITION_REPEAT
                Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> com.velvet.app.recommendation.events.EventRecorder.TRANSITION_SEEK
                Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> com.velvet.app.recommendation.events.EventRecorder.TRANSITION_PLAYLIST_CHANGED
                else -> "OTHER"
            }
            val repeatLabel = when (exo.repeatMode) {
                Player.REPEAT_MODE_ONE -> "ONE"
                Player.REPEAT_MODE_ALL -> "ALL"
                else -> "OFF"
            }
            val newSong = mediaItem.toSong()
            VelvetApp.eventRecorderOrNull()?.onMediaItemTransitionInService(
                newSong = newSong,
                transitionReason = transitionName,
                repeatModeLabel = repeatLabel,
                outgoingPositionMs = exo.currentPosition.coerceAtLeast(0L),
                outgoingDurationMs = exo.duration.coerceAtLeast(0L),
                isPlayingNow = exo.isPlaying,
            )
            failuresInARow = 0
            VelvetApp.library.addRecent(newSong)
            VelvetApp.sessionHistory.record(newSong)
            trimPlayedHistory()
            // Always prefetch & pre-validate upcoming tracks regardless of gapless toggle (P3 fix)
            prefetchUpcoming()
            if (
                !gaplessEnabled &&
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                SleepTimer.state.value !is SleepTimer.State.EndOfSong &&
                exo.isPlaying
            ) {
                gaplessPauseJob?.cancel()
                exo.pause()
                gaplessPauseJob = scope.launch {
                    delay(250L)
                    if (::exo.isInitialized && !gaplessEnabled) exo.play()
                }
            }
            updateLikeButton()
            serviceCheckpointScheduler.scheduleDebounced()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            prefetchUpcoming()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            VelvetApp.eventRecorderOrNull()?.onIsPlayingChanged(
                isPlaying = isPlaying,
                song = exo.currentMediaItem?.toSong(),
                durationMs = exo.duration.coerceAtLeast(0L),
            )
            if (isPlaying) {
                failuresInARow = 0
                exo.currentMediaItem?.mediaId?.let { id ->
                    healingLadder.onPlaybackSuccess(id)
                }
            } else {
                // Do NOT cancel crossfade on transient buffering during seekToNextMediaItem()!
                // User pause / audio-focus loss is handled cleanly in onPlayWhenReadyChanged().
                serviceCheckpointScheduler.flushNow()
            }
        }

        private var rebufferStartedAtMs: Long = 0L

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (rebufferStartedAtMs == 0L) rebufferStartedAtMs = System.currentTimeMillis()
                }
                Player.STATE_READY -> {
                    if (rebufferStartedAtMs > 0L) {
                        val durMs = (System.currentTimeMillis() - rebufferStartedAtMs).coerceAtLeast(0L)
                        rebufferStartedAtMs = 0L
                        com.velvet.app.diagnostics.DiagnosticsLogger.i(
                            "PERF-DEBUG",
                            "ExoPlayer ready after ${durMs}ms buffer",
                        )
                    }
                }
                Player.STATE_ENDED -> {
                    rebufferStartedAtMs = 0L
                    if (exo.hasNextMediaItem()) {
                        exo.seekToNextMediaItem()
                        exo.prepare()
                        exo.play()
                    } else {
                        PlayerConnection.onQueueExhaustedAutoplay(exo.currentMediaItem?.toSong())
                    }
                }
                else -> Unit
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                transientRetryJob?.cancel()
                transientRetryJob = null
                if (crossfadeActive) {
                    cancelCrossfade(restoreVolume = true, reason = "playWhenReady=false($reason)")
                }
            }
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) SleepTimer.onSongEndPause()
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    private fun handleError(error: PlaybackException) {
        val id = exo.currentMediaItem?.mediaId ?: return
        VelvetApp.eventRecorderOrNull()?.onTrackPlaybackError(id)
        healingLadder.selfHealingEnabled = VelvetApp.library.data.value.selfHealingEnabled
        failuresInARow++
        LastErrorTracker.record(error, videoId = id)

        DiagnosticsLogger.w(
            "PlaybackService",
            "onPlayerError: videoId=$id, client=${StreamResolver.peek(id)?.clientId ?: "unknown"}, errorCode=${error.errorCodeName}, " +
                "playbackState=${exo.playbackState}, playWhenReady=${exo.playWhenReady}, " +
                "cause=${error.cause?.javaClass?.simpleName}: ${error.cause?.message?.take(100)}"
        )

        if (!healingLadder.selfHealingEnabled) {
            if (isTemporaryOutage(error)) {
                toast(if (isNetworkDown(error)) "No connection" else "YouTube isn't responding. Try again in a moment")
                return
            }
            if (failuresInARow >= MAX_FAILURES_IN_A_ROW) {
                exo.pause()
                toast("Playback keeps failing. Check your connection, then press play")
                failuresInARow = 0
                return
            }
            val title = exo.currentMediaItem?.mediaMetadata?.title ?: "song"
            toast("Couldn't play $title")
            if (exo.hasNextMediaItem()) {
                exo.seekToNextMediaItem()
                exo.prepare()
                exo.play()
            }
            return
        }

        val category = PlaybackHealingLadder.classifyError(error)
        val decision = healingLadder.handleFailure(
            videoId = id,
            errorCategory = category,
            error = error,
            host = LastErrorTracker.lastError.value?.urlHost,
        )

        when (decision) {
            is HealingDecision.NoAction -> {
                val title = exo.currentMediaItem?.mediaMetadata?.title ?: "song"
                toast("Couldn't play $title")
                if (exo.hasNextMediaItem()) {
                    exo.seekToNextMediaItem()
                    exo.prepare()
                    exo.play()
                } else {
                    PlayerConnection.onQueueExhaustedAutoplay(exo.currentMediaItem?.toSong())
                }
            }
            is HealingDecision.RetryTransient -> {
                transientRetryJob?.cancel()
                val retryGeneration = playbackGeneration
                val failedId = id
                transientRetryJob = scope.launch {
                    delay(decision.backoffMs)
                    withContext(Dispatchers.Main) {
                        if (!isActive) return@withContext
                        if (!exo.playWhenReady) {
                            DiagnosticsLogger.i("SelfHealing", "Transient retry aborted: playback was paused by user")
                            return@withContext
                        }
                        if (playbackGeneration != retryGeneration || exo.currentMediaItem?.mediaId != failedId) {
                            DiagnosticsLogger.i("SelfHealing", "Transient retry aborted: media item changed during backoff")
                            return@withContext
                        }
                        DiagnosticsLogger.i("SelfHealing", "Executing transient retry ${decision.attempt} for $failedId")
                        exo.prepare()
                        exo.play()
                    }
                }
            }
            is HealingDecision.InvalidateAndReResolve -> {
                val retryGeneration = playbackGeneration
                val failedId = decision.videoId
                transientRetryJob?.cancel()
                transientRetryJob = scope.launch {
                    // Evict corrupt cache chunks FIRST on IO so reloadQueue never re-reads broken bytes
                    withContext(Dispatchers.IO) {
                        StreamResolver.invalidate(failedId)
                        evictCacheForVideoBlocking(failedId)
                    }
                    if (!isActive || playbackGeneration != retryGeneration || exo.currentMediaItem?.mediaId != failedId) {
                        return@launch
                    }
                    reloadQueue(exo, resume = true)
                }
            }
            is HealingDecision.TryNextCandidate -> {
                val retryGeneration = playbackGeneration
                val failedId = decision.videoId
                transientRetryJob?.cancel()
                transientRetryJob = scope.launch {
                    withContext(Dispatchers.IO) {
                        StreamResolver.invalidate(failedId)
                        evictCacheForVideoBlocking(failedId)
                    }
                    if (!isActive || playbackGeneration != retryGeneration || exo.currentMediaItem?.mediaId != failedId) {
                        return@launch
                    }
                    reloadQueue(exo, resume = true)
                }
            }
            is HealingDecision.TryNextClient -> {
                val retryGeneration = playbackGeneration
                val failedId = decision.videoId
                transientRetryJob?.cancel()
                transientRetryJob = scope.launch {
                    withContext(Dispatchers.IO) {
                        // Do NOT call togglePreferredClient() — let invalidate() cleanly rotate
                        // through all 3 distinct clients: VISIONOS -> ANDROID_VR -> NEWPIPE.
                        StreamResolver.invalidate(failedId)
                        evictCacheForVideoBlocking(failedId)
                    }
                    if (!isActive || playbackGeneration != retryGeneration || exo.currentMediaItem?.mediaId != failedId) {
                        return@launch
                    }
                    reloadQueue(exo, resume = true)
                }
            }
            is HealingDecision.SkipTrack -> {
                val title = exo.currentMediaItem?.mediaMetadata?.title ?: "song"
                toast("Couldn't play $title. Skipping to next...")
                if (exo.hasNextMediaItem()) {
                    exo.seekToNextMediaItem()
                    exo.prepare()
                    exo.play()
                } else {
                    PlayerConnection.onQueueExhaustedAutoplay(exo.currentMediaItem?.toSong())
                }
            }
            is HealingDecision.CircuitBreakerTrip -> {
                exo.pause()
                healingLadder.reset()
                if (decision.showBanner) {
                    PlayerConnection.showStreamingBrokenBanner(decision.bannerMessage)
                }
            }
        }
    }

    private fun isNetworkDown(error: PlaybackException) =
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT

    private fun isTemporaryOutage(error: PlaybackException): Boolean {
        if (isNetworkDown(error)) return true
        val http = generateSequence(error.cause) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        return http != null && (http.responseCode == 429 || http.responseCode >= 500)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    /**
     * Resolves AND pre-warms the opening ~512 KB of audio bytes directly into ExoPlayer's
     * SimpleCache for the next 5 AND previous 5 tracks (interleaved by proximity: N+1, N-1, ...).
     * Any HTTP 403/410 encountered during pre-warming is healed silently in the background by
     * invalidating the failed client and re-warming with the next client before the user taps Next/Prev.
     */
    private fun startCrossfadeWatcher() {
        crossfadeWatchJob?.cancel()
        crossfadeWatchJob = scope.launch {
            while (isActive) {
                delay(120L)
                val sec = crossfadeSeconds
                if (sec <= 0 || crossfadeActive || !::exo.isInitialized) continue
                if (!exo.isPlaying || exo.playbackState != Player.STATE_READY) continue
                if (SleepTimer.state.value is SleepTimer.State.EndOfSong) continue
                if (exo.repeatMode == Player.REPEAT_MODE_ONE) continue
                val nextIdx = exo.nextMediaItemIndex
                if (nextIdx == C.INDEX_UNSET) continue
                val dur = exo.duration
                if (dur <= 0L || dur == C.TIME_UNSET) continue
                val pos = exo.currentPosition
                val remaining = dur - pos
                val fadeMs = sec * 1000L
                val curItem = exo.currentMediaItem ?: continue
                if (curItem.mediaId == crossfadeArmedForMediaId) continue
                // Guard against songs shorter than 2× fade window
                val effectiveFadeMs = minOf(fadeMs, dur / 2L).coerceAtLeast(500L)
                if (remaining in 400L..effectiveFadeMs) {
                    crossfadeArmedForMediaId = curItem.mediaId
                    beginCrossfade(curItem, pos, effectiveFadeMs, crossfadeStyle)
                }
            }
        }
    }

    /**
     * Plays the outgoing track's tail on an invisible secondary player (`handleAudioFocus = false`)
     * while advancing the PERMANENT primary `exo` to the next track — zero `session.player` swap,
     * zero MediaSession IPC race, zero possibility of restarting the incoming track.
     */
    private fun beginCrossfade(
        outgoingItem: androidx.media3.common.MediaItem,
        outgoingPosMs: Long,
        fadeDurationMs: Long,
        style: CrossfadeStyle,
    ) {
        if (!::sharedMediaSourceFactory.isInitialized) return
        crossfadeRampJob?.cancel()
        crossfadeActive = true
        val tail = fadeOutPlayer ?: run {
            val tUhq = UhqUpscalerProcessor().apply {
                mode = uhqUpscaler.mode
                sourceBitrateKbps = uhqUpscaler.sourceBitrateKbps
            }
            tailUhqUpscaler = tUhq
            ExoPlayer.Builder(this, toneRenderersFactory(tUhq))
                .setMediaSourceFactory(sharedMediaSourceFactory)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    /* handleAudioFocus = */ false,
                )
                .build()
                .also { p ->
                    val primarySid = exo.audioSessionId
                    if (primarySid != C.AUDIO_SESSION_ID_UNSET) {
                        runCatching { p.setAudioSessionId(primarySid) }
                    }
                    fadeOutPlayer = p
                }
        }

        crossfadeRampJob = scope.launch {
            try {
                // Keep outgoing tail on the EXACT same audioSessionId as primary `exo` so
                // ULT Bass / EQ / BassBoost / Virtualizer / Loudness stay 100% active during blend!
                val primarySid = exo.audioSessionId
                if (primarySid != C.AUDIO_SESSION_ID_UNSET && tail.audioSessionId != primarySid) {
                    runCatching { tail.setAudioSessionId(primarySid) }
                }
                // Future-anchored handoff: stage `tail` 900ms ahead of `exo` in STATE_READY while paused,
                // then fire `tail.play()` at the EXACT millisecond `exo` arrives at `anchorPosMs`.
                // Zero tail.seekTo() flush (no cut!) AND zero startup lag (no repeated phrase!).
                val anchorPosMs = (outgoingPosMs + 900L).coerceAtLeast(0L)
                tail.setMediaItem(outgoingItem, anchorPosMs)
                tail.volume = 0f
                tail.playWhenReady = false
                tail.prepare()

                var waitReadyMs = 0L
                while (waitReadyMs < 750L && tail.playbackState != Player.STATE_READY && isActive && crossfadeActive) {
                    delay(12L)
                    waitReadyMs += 12L
                }
                if (!isActive || !crossfadeActive) return@launch
                if (tail.playbackState != Player.STATE_READY) {
                    android.util.Log.w("Crossfade", "Tail not READY in ${waitReadyMs}ms; aborting fade cleanly")
                    return@launch
                }

                // Wait until `exo` hits the exact millisecond anchor `anchorPosMs`
                while (isActive && crossfadeActive && exo.currentPosition < anchorPosMs) {
                    delay(8L)
                }
                if (!isActive || !crossfadeActive) return@launch
                // C1.3 safety check: if the user manually skipped while waiting, abort cleanly
                if (exo.currentMediaItem?.mediaId != outgoingItem.mediaId) {
                    android.util.Log.i("Crossfade", "Aborted: media item changed before blend")
                    return@launch
                }

                tail.play()
                val handoffSteps = 3
                for (step in 1..handoffSteps) {
                    if (!isActive || !crossfadeActive) return@launch
                    val t = step.toFloat() / handoffSteps.toFloat()
                    tail.volume = t
                    exo.volume = 1f - t
                    delay(16L)
                }
                // C4 race guard: confirm media item didn't change during the 48ms handoff before seeking
                if (exo.currentMediaItem?.mediaId != outgoingItem.mediaId) {
                    android.util.Log.i("Crossfade", "Aborted: media changed just before seek")
                    return@launch
                }
                exo.volume = 0f
                exo.seekToNextMediaItem()
                android.util.Log.i(
                    "Crossfade",
                    "Locked ${fadeDurationMs}ms ${style.id} anchor=${anchorPosMs}ms readyIn=${waitReadyMs}ms ${outgoingItem.mediaId} -> ${exo.currentMediaItem?.mediaId}",
                )

                val startMs = android.os.SystemClock.elapsedRealtime()
                while (isActive && crossfadeActive) {
                    val elapsed = (android.os.SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
                    val progress = (elapsed.toFloat() / fadeDurationMs.toFloat()).coerceIn(0f, 1f)
                    val gains = CrossfadeCurve.gains(progress, style)
                    tail.volume = gains.outgoing
                    exo.volume = gains.incoming
                    if (progress >= 1f) {
                        android.util.Log.i("Crossfade", "Completed ${fadeDurationMs}ms ${style.id} cleanly")
                        break
                    }
                    delay(16L)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Crossfade", "Crossfade aborted cleanly", e)
            } finally {
                if (::exo.isInitialized) exo.volume = 1f
                runCatching {
                    tail.stop()
                    tail.clearMediaItems()
                }
                crossfadeActive = false
            }
        }
    }

    private fun cancelCrossfade(restoreVolume: Boolean, reason: String = "manual") {
        if (crossfadeActive || crossfadeRampJob?.isActive == true) {
            android.util.Log.i("Crossfade", "Cancelled ($reason)")
        }
        crossfadeRampJob?.cancel()
        crossfadeRampJob = null
        crossfadeActive = false
        fadeOutPlayer?.let { tail ->
            runCatching {
                tail.stop()
                tail.clearMediaItems()
            }
        }
        if (restoreVolume && ::exo.isInitialized) {
            exo.volume = 1f
        }
    }

    private fun prefetchUpcoming() {
        if (!::exo.isInitialized || !::mediaCacheDataSourceFactory.isInitialized) return
        val curIdx = exo.currentMediaItemIndex
        val total = exo.mediaItemCount
        if (curIdx < 0 || total <= 1) return

        val nextIds = ((curIdx + 1) until minOf(total, curIdx + 1 + StreamResolver.UPCOMING_PREFETCH_COUNT))
            .map { exo.getMediaItemAt(it).mediaId }
            .filter { it.isNotBlank() }
        val prevIds = ((curIdx - 1) downTo maxOf(0, curIdx - StreamResolver.PREVIOUS_PREFETCH_COUNT))
            .map { exo.getMediaItemAt(it).mediaId }
            .filter { it.isNotBlank() }

        if (nextIds.isEmpty() && prevIds.isEmpty()) return

        StreamResolver.prefetchUpcoming(
            videoIds = nextIds,
            count = StreamResolver.UPCOMING_PREFETCH_COUNT,
        ) { id -> VelvetApp.downloads.fileFor(id) != null }

        // Interleave by distance so immediate Next (N+1) and Prev (N-1) warm first
        val orderedTargets = mutableListOf<String>()
        val maxLen = maxOf(nextIds.size, prevIds.size)
        for (i in 0 until maxLen) {
            nextIds.getOrNull(i)?.let(orderedTargets::add)
            prevIds.getOrNull(i)?.let(orderedTargets::add)
        }
        val targetSet = orderedTargets.toSet()

        // Cancel stale jobs outside the active ±5 window so bandwidth isn't wasted
        prewarmJobs.entries.removeIf { (id, job) ->
            if (id !in targetSet) {
                job.cancel()
                true
            } else {
                job.isCompleted
            }
        }

        for (id in orderedTargets.distinct()) {
            if (VelvetApp.downloads.fileFor(id) != null) continue
            if (id in prewarmDone || prewarmJobs.containsKey(id)) continue
            val job = prewarmScope.launch {
                try {
                    prewarmTrackBytes(id)
                } finally {
                    prewarmJobs.remove(id)
                }
            }
            prewarmJobs[id] = job
        }
    }

    /** Downloads opening 512 KB into SimpleCache; heals 403/410 silently via client rotation. */
    private suspend fun prewarmTrackBytes(videoId: String) {
        val activeId = runCatching {
            if (::exo.isInitialized) exo.currentMediaItem?.mediaId else null
        }.getOrNull()
        if (videoId == activeId) return
        val mediaCache = cache(this)
        val buffer = ByteArray(16 * 1024)
        repeat(2) { attempt ->
            val stream = runCatching {
                StreamResolver.resolveInternal(videoId, isPrefetch = true)
            }.getOrNull() ?: return
            val cacheKey = "$CACHE_KEY_VERSION:$videoId:${stream.rendition}"
            if (mediaCache.getCachedBytes(cacheKey, 0L, PREWARM_BYTES) >= PREWARM_BYTES) {
                markPrewarmDone(videoId)
                return
            }
            val ds = mediaCacheDataSourceFactory.createDataSource()
            try {
                val sep = if ('?' in stream.url) "&" else "?"
                val specBuilder = DataSpec.Builder()
                    .setUri(stream.url + sep + "rn=" + requestNumber.incrementAndGet())
                    .setLength(PREWARM_BYTES)
                    .setHttpRequestHeaders(stream.headers)
                    .setKey(cacheKey)
                if (stream.clientId == "NEWPIPE") {
                    specBuilder.setHttpMethod(DataSpec.HTTP_METHOD_POST).setHttpBody(POST_BODY)
                }
                ds.open(specBuilder.build())
                var totalRead = 0L
                while (totalRead < PREWARM_BYTES && kotlinx.coroutines.currentCoroutineContext().isActive) {
                    val toRead = minOf(buffer.size.toLong(), PREWARM_BYTES - totalRead).toInt()
                    val read = ds.read(buffer, 0, toRead)
                    if (read == C.RESULT_END_OF_INPUT || read < 0) break
                    totalRead += read
                }
                if (!kotlinx.coroutines.currentCoroutineContext().isActive) return
                if (totalRead > 0L) {
                    markPrewarmDone(videoId)
                    if (attempt > 0) {
                        android.util.Log.i("AudioPreWarm", "403 HEALED videoId=$videoId client=${stream.clientId} cached=${totalRead / 1024}KB")
                    } else {
                        android.util.Log.d("AudioPreWarm", "READY videoId=$videoId client=${stream.clientId} cached=${totalRead / 1024}KB")
                    }
                    return
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { ds.close() }
                // Evict any partial/corrupt chunk written under this cacheKey BEFORE rotating URL/client,
                // otherwise ExoPlayer reads 0..N from cache and sends a mismatched Range to a new URL.
                val stillActive = runCatching {
                    if (::exo.isInitialized) exo.currentMediaItem?.mediaId else null
                }.getOrNull()
                if (videoId != stillActive) {
                    evictCacheForVideoBlocking(videoId)
                }
                if (attempt == 0) {
                    android.util.Log.w("AudioPreWarm", "Prefetch failed ($videoId client=${stream.clientId}: ${e.javaClass.simpleName}); evicted partial cache & rotating")
                    StreamResolver.invalidate(videoId)
                } else {
                    android.util.Log.w("AudioPreWarm", "Prefetch retry exhausted ($videoId client=${stream.clientId}: ${e.message?.take(60)})")
                }
            } finally {
                runCatching { ds.close() }
            }
        }
    }

    /** Keeps at most [HISTORY_KEPT] already-played songs in the queue so long sessions stay light. */
    private fun trimPlayedHistory() {
        val index = exo.currentMediaItemIndex
        if (index > HISTORY_KEPT + 10) exo.removeMediaItems(0, index - HISTORY_KEPT)
    }

    companion object {
        private val POST_BODY = byteArrayOf(0x78, 0)
        private const val PREWARM_BYTES = 512L * 1024L // Opening 512 KB (~25-30s of Opus audio)
        private const val HISTORY_KEPT = 50
        private const val MAX_FAILURES_IN_A_ROW = 3
        private const val CACHE_KEY_VERSION = "v2"
        private const val MIN_CACHE_BYTES = 256L * 1024 * 1024 // 256 MB floor
        private const val MAX_CACHE_BYTES = 4L * 1024 * 1024 * 1024 // Up to 4 GB song cache

        private fun resolveCacheMaxBytes(cacheDir: File): Long {
            val available = runCatching {
                android.os.StatFs(cacheDir.absolutePath).availableBytes
            }.getOrDefault(MAX_CACHE_BYTES)
            // Dynamically use up to 25% of free storage, capped at 4 GB with a 256 MB floor
            return (available / 4L).coerceIn(MIN_CACHE_BYTES, MAX_CACHE_BYTES)
        }

        /** The live player, for the sleep timer and equalizer. Null when the service isn't running. */
        var player: ExoPlayer? = null
            private set

        @Volatile
        private var serviceInstance: PlaybackService? = null

        /** Cancels any active crossfade cleanly when manual navigation occurs (Chunk G — C1). */
        fun cancelCrossfadeNow(reason: String = "manual") {
            serviceInstance?.cancelCrossfade(restoreVolume = true, reason = reason)
        }

        private var sharedCache: SimpleCache? = null
        private val cacheExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "velvet-cache-init").apply { isDaemon = true }
        }

        internal fun warmUpCacheAsync(context: Context) {
            if (sharedCache != null) return
            val appCtx = context.applicationContext
            cacheExecutor.execute {
                runCatching { cache(appCtx) }
            }
        }

        // SimpleCache allows one instance per folder per process, and the service can be recreated
        @Synchronized
        internal fun cache(context: Context): SimpleCache {
            sharedCache?.let { return it }
            val dir = File(context.cacheDir, "media2").apply { if (!exists()) mkdirs() }
            return SimpleCache(
                dir,
                LeastRecentlyUsedCacheEvictor(resolveCacheMaxBytes(dir)),
                StandaloneDatabaseProvider(context),
            ).also { sharedCache = it }
        }

        fun cacheBytes(): Long = sharedCache?.cacheSpace ?: 0L

        /** Reloads the queue at the same spot, e.g. so a quality switch takes effect right away. */
        fun reloadCurrent() {
            val p = player ?: return
            reloadQueue(p, resume = p.playWhenReady)
        }

        /** Evicts cached chunks for a single videoId synchronously (call off-main). */
        internal fun evictCacheForVideoBlocking(videoId: String) {
            if (videoId.isBlank()) return
            val cacheRef = sharedCache ?: return
            val prefix = "$CACHE_KEY_VERSION:$videoId:"
            runCatching {
                cacheRef.keys.toList()
                    .filter { it.startsWith(prefix) }
                    .forEach { cacheRef.removeResource(it) }
            }
        }

        /** Evicts cached chunks for a single videoId so corrupt stream fragments can be re-fetched cleanly. */
        fun evictCacheForVideo(videoId: String) {
            if (videoId.isBlank()) return
            if (sharedCache == null) return
            cacheExecutor.execute { evictCacheForVideoBlocking(videoId) }
        }

        /** Clears stream resolver in-memory cache and ExoPlayer cache, sparing the actively playing track. */
        fun clearStreamCache() {
            StreamResolver.clearCache()
            val cacheRef = sharedCache ?: return
            val activePrefix = player?.currentMediaItem?.mediaId
                ?.takeIf { it.isNotBlank() }
                ?.let { "$CACHE_KEY_VERSION:$it:" }
            cacheExecutor.execute {
                runCatching {
                    cacheRef.keys.toList()
                        .filter { activePrefix == null || !it.startsWith(activePrefix) }
                        .forEach { key -> cacheRef.removeResource(key) }
                }
            }
        }

        /** Invalidate current song stream and reload/retry playback immediately. */
        fun reResolveAndRetryCurrent() {
            val p = player ?: return
            val currentId = p.currentMediaItem?.mediaId
            if (currentId != null) {
                StreamResolver.invalidate(currentId)
            }
            reloadQueue(p, resume = true)
        }

        // Replace ONLY the failing media item at the same position so the rest of the queue/timeline stays intact.
        private fun reloadQueue(p: ExoPlayer, resume: Boolean) {
            if (p.mediaItemCount == 0) return
            val index = p.currentMediaItemIndex
            if (index in 0 until p.mediaItemCount) {
                val position = p.currentPosition.coerceAtLeast(0L)
                val currentItem = p.getMediaItemAt(index)
                runCatching {
                    p.replaceMediaItem(index, currentItem)
                    p.seekTo(index, position)
                    p.prepare()
                    p.playWhenReady = resume
                }.onFailure { err ->
                    DiagnosticsLogger.w("PlaybackService", "reloadQueue (single-item) failed: ${err.message}")
                }
                return
            }
            val items = (0 until p.mediaItemCount).map { p.getMediaItemAt(it) }
            if (items.isEmpty()) return
            runCatching {
                p.setMediaItems(items, 0, 0L)
                p.prepare()
                p.playWhenReady = resume
            }.onFailure { err ->
                DiagnosticsLogger.w("PlaybackService", "reloadQueue failed: ${err.message}")
            }
        }
    }
}
