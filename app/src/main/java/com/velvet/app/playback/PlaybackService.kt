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
    private val requestNumber = AtomicLong()

    private var failuresInARow = 0
    private var announcedSessionId = C.AUDIO_SESSION_ID_UNSET
    private val healingLadder = PlaybackHealingLadder()
    private var uhqUpscaler = UhqUpscalerProcessor()
    private lateinit var crossfadeMediaSourceFactory: DefaultMediaSourceFactory
    private var crossfadeDeck: ExoPlayer? = null
    private var crossfadeDeckUhq: UhqUpscalerProcessor? = null
    private var stagedNextMediaId: String? = null
    private var crossfadeMonitorJob: Job? = null
    private var crossfadeActive: Boolean = false
    @Volatile private var crossfadeSeconds: Int = 0
    @Volatile private var crossfadeStyle: CrossfadeStyle = CrossfadeStyle.SMOOTH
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
        val routed = DefaultDataSource.Factory(this, cached)
        val resolving = ResolvingDataSource.Factory(routed) { spec -> resolve(spec) }
        crossfadeMediaSourceFactory = DefaultMediaSourceFactory(resolving)

        val (initialDeck, initialUhq) = buildDeckPlayer(handleAudioFocus = true)
        uhqUpscaler = initialUhq
        exo = initialDeck
        exo.addListener(listener)
        if (SleepTimer.state.value is SleepTimer.State.EndOfSong) {
            exo.pauseAtEndOfMediaItems = true
        }
        player = exo
        onAudioSession(exo.audioSessionId)
        scope.launch {
            VelvetApp.library.data.map { it.eq }.distinctUntilChanged().collect { eq ->
                val targetUhq = UhqUpscalerProcessor.Mode.fromId(eq.uhqMode)
                uhqUpscaler.mode = targetUhq
                crossfadeDeckUhq?.mode = targetUhq
                crossfadeSeconds = eq.crossfadeSeconds.coerceIn(0, 12)
                crossfadeStyle = CrossfadeStyle.fromId(eq.crossfadeStyle)
                if (crossfadeSeconds == 0) cancelCrossfade()
                else startCrossfadeMonitor()
                audioFxScope.launch { AudioFx.apply(eq) }
            }
        }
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
        cancelCrossfade()
        crossfadeMonitorJob?.cancel()
        crossfadeMonitorJob = null
        val destroyedSessionId = announcedSessionId
        scope.cancel()
        audioFxScope.cancel()
        CoroutineScope(Dispatchers.IO).launch { runCatching { AudioFx.releaseIfSession(destroyedSessionId) } }
        SleepTimer.cancel()
        announce(announcedSessionId, open = false)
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
            ?.let { uhqUpscaler.sourceBitrateKbps = it }
        // Same request shape NewPipe's player uses for googlevideo URLs
        val sep = if ('?' in stream.url) "&" else "?"
        return spec.buildUpon()
            .setUri(stream.url + sep + "rn=" + requestNumber.incrementAndGet())
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(POST_BODY)
            .setHttpRequestHeaders(spec.httpRequestHeaders + stream.headers)
            .setKey("$CACHE_KEY_VERSION:$id:${stream.rendition}")
            .build()
    }

    private fun buildDeckPlayer(handleAudioFocus: Boolean): Pair<ExoPlayer, UhqUpscalerProcessor> {
        val deckUhq = UhqUpscalerProcessor().apply {
            mode = UhqUpscalerProcessor.Mode.fromId(VelvetApp.library.data.value.eq.uhqMode)
            sourceBitrateKbps = uhqUpscaler.sourceBitrateKbps
        }
        val renderersFactory = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink {
                return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput || deckUhq.mode != UhqUpscalerProcessor.Mode.OFF)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(deckUhq))
                    .build()
            }
        }
        val p = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(crossfadeMediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                handleAudioFocus,
            )
            .setHandleAudioBecomingNoisy(handleAudioFocus)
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

    private fun cancelCrossfade() {
        crossfadeActive = false
        stagedNextMediaId = null
        runCatching { crossfadeDeck?.release() }
        crossfadeDeck = null
        crossfadeDeckUhq = null
        if (::exo.isInitialized) exo.volume = 1f
    }

    private fun preStageNextDeck(nextItem: MediaItem) {
        val nextId = nextItem.mediaId
        if (stagedNextMediaId == nextId && crossfadeDeck != null) return
        runCatching { crossfadeDeck?.release() }
        val (deck, deckUhq) = runCatching { buildDeckPlayer(handleAudioFocus = false) }.getOrNull() ?: return
        deck.volume = 0f
        deck.setMediaItem(nextItem)
        deck.prepare()
        deck.playWhenReady = false
        crossfadeDeck = deck
        crossfadeDeckUhq = deckUhq
        stagedNextMediaId = nextId
    }

    private fun startCrossfadeMonitor() {
        if (crossfadeMonitorJob?.isActive == true) return
        crossfadeMonitorJob = scope.launch {
            while (isActive && crossfadeSeconds > 0) {
                delay(200L)
                if (!::exo.isInitialized || crossfadeActive) continue
                if (!exo.isPlaying || !exo.hasNextMediaItem()) continue
                if (exo.repeatMode == Player.REPEAT_MODE_ONE) continue
                if (SleepTimer.state.value is SleepTimer.State.EndOfSong) continue
                val dur = exo.duration
                if (dur <= 0L) continue
                val fadeMs = crossfadeSeconds * 1000L
                val stageWindowMs = fadeMs + 6_000L
                val remaining = dur - exo.currentPosition
                val nextIndex = exo.nextMediaItemIndex
                val nextItem = if (nextIndex != C.INDEX_UNSET) exo.getMediaItemAt(nextIndex) else null
                if (nextItem == null) continue

                // Pre-stage incoming deck ~6s before fade window (ytm-rs rule) so fade starts with 0ms buffer lag
                if (remaining in (fadeMs + 1L)..stageWindowMs) {
                    preStageNextDeck(nextItem)
                } else if (remaining in 400L..fadeMs) {
                    runCrossfadeRoleSwap(nextIndex, nextItem, minOf(fadeMs, remaining - 150L))
                }
            }
        }
    }

    /**
     * TRUE ZERO-GLITCH DUAL-DECK ROLE SWAP (Spotify / ytm-rs architecture):
     * - Incoming deck starts at 0:00 and plays continuously WITHOUT ANY seek, flush, or pause.
     * - At t = 1.0, the incoming deck is promoted to `exo` / `MediaSession.player` untouched.
     * - History & remaining queue items are spliced around it via `addMediaItems` (100% gapless).
     */
    private suspend fun runCrossfadeRoleSwap(nextIndex: Int, nextItem: MediaItem, fadeMs: Long) {
        val style = crossfadeStyle
        val startId = exo.currentMediaItem?.mediaId
        val nextId = nextItem.mediaId

        val (deck, deckUhq) = if (crossfadeDeck != null && stagedNextMediaId == nextId) {
            crossfadeDeck!! to (crossfadeDeckUhq ?: UhqUpscalerProcessor())
        } else {
            runCatching { crossfadeDeck?.release() }
            val created = runCatching { buildDeckPlayer(handleAudioFocus = false) }.getOrNull() ?: return
            created.first.volume = 0f
            created.first.setMediaItem(nextItem)
            created.first.prepare()
            created
        }

        if (deck.mediaItemCount == 0) {
            DiagnosticsLogger.w("CROSSFADE", "Aborting promotion: deck has 0 mediaItems nextId=$nextId")
            runCatching { deck.release() }
            return
        }

        crossfadeActive = true
        crossfadeDeck = deck
        crossfadeDeckUhq = deckUhq
        stagedNextMediaId = nextId

        var promoted = false
        try {
            deck.volume = 0f
            deck.play()

            // Wait briefly only if the pre-staged deck still isn't ready
            val prepStart = android.os.SystemClock.elapsedRealtime()
            while (kotlin.coroutines.coroutineContext.isActive && crossfadeActive &&
                deck.playbackState == Player.STATE_BUFFERING &&
                android.os.SystemClock.elapsedRealtime() - prepStart < 1_500L
            ) {
                if (!exo.isPlaying || exo.currentMediaItem?.mediaId != startId) {
                    cancelCrossfade()
                    return
                }
                delay(20L)
            }

            // 60Hz silky-smooth fade loop
            val startMs = android.os.SystemClock.elapsedRealtime()
            val safeFadeMs = fadeMs.coerceAtLeast(400L)
            while (kotlin.coroutines.coroutineContext.isActive && crossfadeActive) {
                if (!exo.isPlaying || exo.currentMediaItem?.mediaId != startId) {
                    cancelCrossfade()
                    return
                }
                val t = ((android.os.SystemClock.elapsedRealtime() - startMs).toFloat() / safeFadeMs).coerceIn(0f, 1f)
                val g = CrossfadeCurve.gains(t, style)
                exo.volume = g.outgoing
                deck.volume = g.incoming
                if (t >= 1f) break
                val durA = exo.duration
                if (durA > 0L && (durA - exo.currentPosition) <= 180L) break
                delay(16L)
            }

            if (!crossfadeActive || exo.currentMediaItem?.mediaId != startId) {
                cancelCrossfade()
                return
            }

            // Snapshot queue around `nextIndex` from outgoing deck before role swap
            val oldDeck = exo
            val itemCount = oldDeck.mediaItemCount
            val beforeItems = (0 until nextIndex).map { oldDeck.getMediaItemAt(it) }
            val afterItems = ((nextIndex + 1) until itemCount).map { oldDeck.getMediaItemAt(it) }
            val prevRepeatMode = oldDeck.repeatMode
            val prevShuffle = oldDeck.shuffleModeEnabled

            // Zero-glitch promotion: `deck` NEVER pauses, seeks, or flushes!
            deck.volume = 1f
            deck.repeatMode = prevRepeatMode
            deck.shuffleModeEnabled = prevShuffle
            deck.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            if (beforeItems.isNotEmpty()) deck.addMediaItems(0, beforeItems)
            if (afterItems.isNotEmpty()) deck.addMediaItems(afterItems)
            DiagnosticsLogger.i(
                "CROSSFADE",
                "Promoting deck startId=$startId -> nextId=$nextId before=${beforeItems.size} after=${afterItems.size} deckTotal=${deck.mediaItemCount}",
            )

            // Inform PlayerConnection FIRST so when MediaSession swaps players,
            // reconcileFromPlayer() sees `prevQueueCurrentId == nextSong.id` and NEVER calls syncToExoPlayer/seekTo(0)!
            val newSong = nextItem.toSong()
            PlayerConnection.onCrossfadePromoted(newSong)

            oldDeck.removeListener(listener)
            uhqUpscaler = deckUhq
            exo = deck
            player = deck
            deck.addListener(listener)
            session?.setPlayer(deck)
            onAudioSession(deck.audioSessionId)
            promoted = true

            // Keep state, history, recents & prefetch cleanly in sync
            VelvetApp.library.addRecent(newSong)
            VelvetApp.sessionHistory.record(newSong)
            trimPlayedHistory()
            if (gaplessEnabled) prefetchUpcoming()
            if (crossfadeSeconds > 0) startCrossfadeMonitor()
            updateLikeButton()
            serviceCheckpointScheduler.scheduleDebounced()

            // Release old outgoing deck cleanly after promoting `deck`
            oldDeck.pause()
            oldDeck.release()
        } finally {
            if (!promoted) {
                runCatching { deck.release() }
                if (::exo.isInitialized) exo.volume = 1f
            }
            crossfadeDeck = null
            crossfadeDeckUhq = null
            stagedNextMediaId = null
            crossfadeActive = false
        }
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
            if (gaplessEnabled) {
                prefetchUpcoming()
            } else if (
                crossfadeSeconds == 0 &&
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
            if (gaplessEnabled) prefetchUpcoming()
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
                if (crossfadeSeconds > 0) startCrossfadeMonitor()
            } else {
                if (crossfadeActive) cancelCrossfade()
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
                    }
                }
                else -> Unit
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                transientRetryJob?.cancel()
                transientRetryJob = null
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
            "onPlayerError: videoId=$id, errorCode=${error.errorCodeName}, " +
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
                StreamResolver.invalidate(decision.videoId)
                evictCacheForVideo(decision.videoId)
                reloadQueue(exo, resume = true)
            }
            is HealingDecision.TryNextCandidate -> {
                StreamResolver.invalidate(decision.videoId)
                reloadQueue(exo, resume = true)
            }
            is HealingDecision.TryNextClient -> {
                StreamResolver.togglePreferredClient()
                StreamResolver.invalidate(decision.videoId)
                reloadQueue(exo, resume = true)
            }
            is HealingDecision.SkipTrack -> {
                val title = exo.currentMediaItem?.mediaMetadata?.title ?: "song"
                toast("Couldn't play $title. Skipping to next...")
                if (exo.hasNextMediaItem()) {
                    exo.seekToNextMediaItem()
                    exo.prepare()
                    exo.play()
                }
            }
            is HealingDecision.CircuitBreakerTrip -> {
                exo.pause()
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

    /** Resolve stream URLs early for the next 3 upcoming songs so advancing is instant. */
    private fun prefetchUpcoming() {
        if (!::exo.isInitialized) return
        val curIdx = exo.currentMediaItemIndex
        val upcomingIds = if (curIdx >= 0 && curIdx + 1 < exo.mediaItemCount) {
            val end = minOf(exo.mediaItemCount, curIdx + 1 + StreamResolver.UPCOMING_PREFETCH_COUNT)
            (curIdx + 1 until end).map { exo.getMediaItemAt(it).mediaId }
        } else {
            val next = exo.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET } ?: return
            listOf(exo.getMediaItemAt(next).mediaId)
        }
        StreamResolver.prefetchUpcoming(
            videoIds = upcomingIds,
            count = StreamResolver.UPCOMING_PREFETCH_COUNT,
        ) { id -> VelvetApp.downloads.fileFor(id) != null }
    }

    /** Keeps at most [HISTORY_KEPT] already-played songs in the queue so long sessions stay light. */
    private fun trimPlayedHistory() {
        val index = exo.currentMediaItemIndex
        if (index > HISTORY_KEPT + 10) exo.removeMediaItems(0, index - HISTORY_KEPT)
    }

    companion object {
        private val POST_BODY = byteArrayOf(0x78, 0)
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

        /** Evicts cached chunks for a single videoId so corrupt stream fragments can be re-fetched cleanly. */
        fun evictCacheForVideo(videoId: String) {
            if (videoId.isBlank()) return
            val cacheRef = sharedCache ?: return
            val prefix = "$CACHE_KEY_VERSION:$videoId:"
            cacheExecutor.execute {
                runCatching {
                    cacheRef.keys.toList()
                        .filter { it.startsWith(prefix) }
                        .forEach { cacheRef.removeResource(it) }
                }
            }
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

        // a fresh media source for the current song, at the same position
        private fun reloadQueue(p: ExoPlayer, resume: Boolean) {
            if (p.mediaItemCount == 0) return
            val items = (0 until p.mediaItemCount).map { p.getMediaItemAt(it) }
            if (items.isEmpty()) return
            val rawIndex = p.currentMediaItemIndex
            val index = if (rawIndex in items.indices) rawIndex else 0
            val position = if (index == rawIndex) p.currentPosition.coerceAtLeast(0L) else 0L
            runCatching {
                p.setMediaItems(items, index, position)
                p.prepare()
                p.playWhenReady = resume
            }.onFailure { err ->
                DiagnosticsLogger.w("PlaybackService", "reloadQueue failed: ${err.message}")
            }
        }
    }
}
