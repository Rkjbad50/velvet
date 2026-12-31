package com.velvet.app.engine

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import android.media.audiofx.AudioEffect
import com.velvet.app.VelvetApp
import com.velvet.app.data.Song
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.playback.NetworkLossDetector
import com.velvet.app.ui.MainActivity
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Phase 2 of VELVET's new playback engine (`com.velvet.app.engine`).
 *
 * Adds:
 * - Aeri Mobile's `VISIONOS` -> `IOS_PRODUCER` YouTube clients (behind JioSaavn exact match)
 * - 403/410 refresh once -> 10-minute refusal block -> next source
 * - `NetworkWait` with validated `NetworkCallback` auto-resume
 * - Online network retry (up to 5 retries, 2s apart)
 * - Stream retry (up to 2 retries with fresh resolve), skip, pause after 3 consecutive failures
 */
@OptIn(UnstableApi::class)
class EnginePlaybackService : MediaSessionService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioFxScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var activeUhq: com.velvet.app.playback.UhqUpscalerProcessor? = null
    @Volatile private var spareUhq: com.velvet.app.playback.UhqUpscalerProcessor? = null
    private var bitmapLoader: EngineBitmapLoader? = null
    private val refusals = EngineRefusalTracker()
    private val failedSongs = EngineFailedSongs()
    private val networkWait = EngineNetworkWait()
    private val activeSourceById = ConcurrentHashMap<String, String>()
    private val networkRetriesById = ConcurrentHashMap<String, Int>()
    private var lastRecordedSongId: String? = null
    private var retryJob: Job? = null
    private var checkpointJob: Job? = null
    private var announcedAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastPlaybackState: Int = Player.STATE_IDLE
    private var lastLikeSongId: String? = null
    private var lastLikeState: Boolean? = null

    private lateinit var swapPlayer: EngineSwapPlayer
    private val exoPlayer: ExoPlayer get() = swapPlayer.active
    private lateinit var playerListener: Player.Listener
    private lateinit var queueStore: EngineQueueStore
    private lateinit var radioRefill: EngineRadioRefill
    private lateinit var crossfader: EngineCrossfader
    private var lastShuffleOrder: List<Int>? = null
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        DiagnosticsLogger.i("EngineService", "Creating EnginePlaybackService (Phase 5 + Aeri SwapCrossfade)")
        setMediaNotificationProvider(
            androidx.media3.session.DefaultMediaNotificationProvider.Builder(this)
                .build()
                .apply { setSmallIcon(com.velvet.app.R.drawable.ic_velvet_mono) },
        )
        queueStore = EngineQueueStore(File(filesDir, "engine_queue.json"))

        val fallbackFactory = DefaultMediaSourceFactory(this)
        val resolvingFactory = object : MediaSource.Factory by fallbackFactory {
            override fun createMediaSource(mediaItem: MediaItem): MediaSource =
                EngineResolvingMediaSource(
                    context = this@EnginePlaybackService,
                    sourceItem = mediaItem,
                    scope = scope,
                    refusals = refusals,
                    onSourceResolved = { id, source, quality ->
                        activeSourceById[id] = source
                        qualityById[id] = quality
                    },
                )
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val initialUhq = com.velvet.app.playback.UhqUpscalerProcessor().apply {
            mode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.fromId(VelvetApp.library.data.value.eq.uhqMode)
        }
        activeUhq = initialUhq

        val initialPlayer = ExoPlayer.Builder(this, toneRenderersFactory(initialUhq))
            .setMediaSourceFactory(resolvingFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        playerListener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    exoPlayer.currentMediaItem?.mediaId?.let { id ->
                        failedSongs.loaded(id)
                        networkRetriesById.remove(id)
                        activeSourceById[id]?.let { src -> refusals.onSucceeded(id, src) }
                        networkWait.over()
                    }
                }
                lastPlaybackState = playbackState
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                retryJob?.cancel()
                failedSongs.songChanged()
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    radioRefill.onQueueReplaced()
                }
                mediaItem?.let { mi ->
                    if (mi.mediaMetadata.artworkUri == null && com.velvet.app.data.isValidVideoId(mi.mediaId)) {
                        val idx = exoPlayer.currentMediaItemIndex
                        if (idx in 0 until exoPlayer.mediaItemCount) {
                            val fallbackUri = android.net.Uri.parse("https://i.ytimg.com/vi/${mi.mediaId}/hqdefault.jpg")
                            val repaired = mi.buildUpon()
                                .setMediaMetadata(mi.mediaMetadata.buildUpon().setArtworkUri(fallbackUri).build())
                                .build()
                            runCatching { exoPlayer.replaceMediaItem(idx, repaired) }
                        }
                    }
                    recordSongHistory(mi)
                }
                mediaItem?.mediaId?.let { radioRefill.onSongStarted(it) }
                updateNotificationLikeButton()
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && mediaItem != null) {
                    val autoEnabled = runCatching { VelvetApp.library.data.value.autoplay }.getOrDefault(true)
                    if (EngineQueuePlan.shouldPauseForAutoplayOff(mediaItem.engineOrigin(), autoEnabled)) {
                        DiagnosticsLogger.i("EngineQueue", "Autoplay off; pausing before Auto item id=${mediaItem.mediaId}")
                        exoPlayer.pause()
                    }
                }
                radioRefill.check()
                crossfader.cancel()
                crossfader.schedule()
                persistQueueAsync()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    exoPlayer.currentMediaItem?.let(::recordSongHistory)
                    radioRefill.check()
                    crossfader.schedule()
                    startPeriodicCheckpoint()
                } else {
                    crossfader.cancel()
                    checkpointJob?.cancel()
                    checkpointJob = null
                    persistQueueAsync()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    crossfader.cancel()
                    crossfader.schedule()
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                announceAudioSession(audioSessionId)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (shuffleModeEnabled && exoPlayer.mediaItemCount > 0) {
                    val origins = (0 until exoPlayer.mediaItemCount).map {
                        exoPlayer.getMediaItemAt(it).engineOrigin()
                    }
                    val order = EngineQueuePlan.shuffleOrder(
                        size = exoPlayer.mediaItemCount,
                        currentIndex = exoPlayer.currentMediaItemIndex,
                        origins = origins,
                    )
                    lastShuffleOrder = order.toList()
                    exoPlayer.setShuffleOrder(EngineQueueShuffleOrder(order))
                    DiagnosticsLogger.i("EngineQueue", "Shuffle enabled: size=${order.size} current=${exoPlayer.currentMediaItemIndex}")
                } else {
                    lastShuffleOrder = null
                }
                persistQueueAsync()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                persistQueueAsync()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    networkWait.over()
                    retryJob?.cancel()
                }
                persistQueueAsync()
            }

            override fun onPlayerError(error: PlaybackException) {
                handleError(error)
            }
        }

        swapPlayer = EngineSwapPlayer(
            initial = initialPlayer,
            attachListeners = { p -> p.addListener(playerListener) },
            detachListeners = { p -> p.removeListener(playerListener) },
        )
        initialPlayer.addListener(playerListener)

        radioRefill = EngineRadioRefill(
            player = initialPlayer,
            scope = scope,
            mainHandler = mainHandler,
            onAppended = {
                persistQueueAsync()
                com.velvet.app.ui.PlayerConnection.notifyEngineTimelineChanged()
            },
        )

        crossfader = EngineCrossfader(
            swapPlayer = swapPlayer,
            mainHandler = mainHandler,
            createSparePlayer = {
                val nextUhq = com.velvet.app.playback.UhqUpscalerProcessor().apply {
                    mode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.fromId(VelvetApp.library.data.value.eq.uhqMode)
                }
                spareUhq = nextUhq
                val sharedSessionId = exoPlayer.audioSessionId
                ExoPlayer.Builder(this, toneRenderersFactory(nextUhq))
                    .setMediaSourceFactory(resolvingFactory)
                    .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
                    .build()
                    .also { spare ->
                        // Share the primary audioSessionId so EQ / ULT Bass / Virtualizer / Loudness stay active during crossfade!
                        if (sharedSessionId != C.AUDIO_SESSION_ID_UNSET && sharedSessionId > 0) {
                            runCatching { spare.audioSessionId = sharedSessionId }
                        }
                    }
            },
            onSwapped = { newActive ->
                activeUhq = spareUhq ?: activeUhq
                spareUhq = null
                radioRefill.updatePlayer(newActive)
                newActive.currentMediaItem?.let {
                    recordSongHistory(it)
                    radioRefill.onSongStarted(it.mediaId)
                }
                if (newActive.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                    announceAudioSession(newActive.audioSessionId)
                }
                updateNotificationLikeButton(force = true)
                activeServicePlayer = newActive
                persistQueueAsync()
            },
        )

        restoreQueueIfNeeded()
        registerNetworkCallback()
        if (exoPlayer.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            announceAudioSession(exoPlayer.audioSessionId)
        }
        activeServicePlayer = exoPlayer
        activeInstance = this

        // Keep 10-Band EQ, ULT Bass, Virtualizer, LoudnessEnhancer & UHQ Upscaler live-synced with Library settings.
        scope.launch {
            var lastEq: com.velvet.app.data.EqSettings? = null
            VelvetApp.library.data.collect { data ->
                val eq = data.eq
                if (eq == lastEq) return@collect
                lastEq = eq
                val uhqMode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.fromId(eq.uhqMode)
                activeUhq?.mode = uhqMode
                spareUhq?.mode = uhqMode
                audioFxScope.launch { com.velvet.app.playback.AudioFx.apply(eq) }
            }
        }

        // Keep notification / lock-screen Like button synced with Library likes across all tracks & OEM skins.
        scope.launch {
            VelvetApp.library.likedIds.collect {
                mainHandler.post { updateNotificationLikeButton() }
            }
        }

        // Enforce Autoplay OFF immediately on the single source of truth (ExoPlayer timeline).
        scope.launch {
            var lastAutoplay: Boolean? = null
            VelvetApp.library.data.collect { data ->
                val enabled = data.autoplay
                if (enabled == lastAutoplay) return@collect
                lastAutoplay = enabled
                mainHandler.post {
                    if (!enabled) {
                        radioRefill.clearRadioMode()
                        radioRefill.onQueueReplaced()
                        val removed = stripUpcomingAutoItems(exoPlayer)
                        if (removed > 0) {
                            DiagnosticsLogger.i("EngineQueue", "Autoplay off; stripped $removed upcoming Auto items")
                            persistQueueAsync()
                        }
                        com.velvet.app.ui.PlayerConnection.notifyEngineTimelineChanged()
                    } else {
                        radioRefill.check()
                    }
                }
            }
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val loader = EngineBitmapLoader(this)
        bitmapLoader = loader
        session = MediaSession.Builder(this, swapPlayer)
            .setCallback(sessionCallback)
            .setSessionActivity(openApp)
            .setBitmapLoader(androidx.media3.session.CacheBitmapLoader(loader))
            .build()
        updateNotificationLikeButton(force = true)
    }

    private fun currentSongFromItem(item: MediaItem?): Song? {
        val mi = item ?: return null
        val id = mi.mediaId.takeIf { it.isNotBlank() } ?: return null
        val md = mi.mediaMetadata
        val title = md.title?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val artist = md.artist?.toString().orEmpty()
        val album = md.albumTitle?.toString()
        val thumb = md.artworkUri?.toString()?.takeIf { it.isNotBlank() }
            ?: runCatching { VelvetApp.library.data.value.recent.firstOrNull { it.id == id }?.thumb }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: if (com.velvet.app.data.isValidVideoId(id)) "https://i.ytimg.com/vi/$id/hqdefault.jpg" else null
        return Song(id = id, title = title, artist = artist, album = album, thumb = thumb)
    }

    private fun updateNotificationLikeButton(force: Boolean = false) {
        val sess = session ?: return
        val song = currentSongFromItem(exoPlayer.currentMediaItem) ?: return
        val isLiked = song.id in VelvetApp.library.likedIds.value
        if (!force && lastLikeSongId == song.id && lastLikeState == isLiked) return
        lastLikeSongId = song.id
        lastLikeState = isLiked
        val likeCommand = androidx.media3.session.SessionCommand(
            ACTION_TOGGLE_LIKE,
            android.os.Bundle.EMPTY,
        )
        val likeButton = androidx.media3.session.CommandButton.Builder(
            if (isLiked) androidx.media3.session.CommandButton.ICON_HEART_FILLED
            else androidx.media3.session.CommandButton.ICON_HEART_UNFILLED,
        )
            .setSessionCommand(likeCommand)
            .setIconResId(
                if (isLiked) com.velvet.app.R.drawable.ic_heart_filled
                else com.velvet.app.R.drawable.ic_heart_outline,
            )
            .setDisplayName(if (isLiked) "Unlike" else "Like")
            .setEnabled(true)
            .setSlots(
                androidx.media3.session.CommandButton.SLOT_FORWARD_SECONDARY,
                androidx.media3.session.CommandButton.SLOT_BACK_SECONDARY,
                androidx.media3.session.CommandButton.SLOT_OVERFLOW,
            )
            .build()
        sess.setCustomLayout(listOf(likeButton))
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(
                    androidx.media3.session.SessionCommand(
                        ACTION_TOGGLE_LIKE,
                        android.os.Bundle.EMPTY,
                    ),
                )
                .build()
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_STOP)
                .build()
            return MediaSession.ConnectionResult.accept(sessionCommands, playerCommands)
        }

        override fun onPostConnect(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ) {
            super.onPostConnect(mediaSession, controller)
            updateNotificationLikeButton(force = true)
        }

        override fun onCustomCommand(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: androidx.media3.session.SessionCommand,
            args: android.os.Bundle,
        ): com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.SessionResult> {
            if (customCommand.customAction == ACTION_TOGGLE_LIKE) {
                val song = currentSongFromItem(exoPlayer.currentMediaItem)
                if (song != null) {
                    mainHandler.post {
                        VelvetApp.library.toggleLike(song)
                        updateNotificationLikeButton(force = true)
                    }
                }
                return com.google.common.util.concurrent.Futures.immediateFuture(
                    androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS),
                )
            }
            return super.onCustomCommand(mediaSession, controller, customCommand, args)
        }
    }

    private fun recordSongHistory(item: MediaItem) {
        val id = item.mediaId.takeIf { it.isNotBlank() } ?: return
        if (id == lastRecordedSongId) return
        val md = item.mediaMetadata
        val title = md.title?.toString()?.takeIf { it.isNotBlank() } ?: return
        val artist = md.artist?.toString().orEmpty()
        val album = md.albumTitle?.toString().orEmpty()
        val thumb = md.artworkUri?.toString()?.takeIf { it.isNotBlank() }
            ?: runCatching { com.velvet.app.ui.PlayerConnection.current?.takeIf { it.id == id }?.thumb }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { VelvetApp.library.data.value.recent.firstOrNull { it.id == id }?.thumb }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: if (com.velvet.app.data.isValidVideoId(id)) "https://i.ytimg.com/vi/$id/hqdefault.jpg" else null
        val song = com.velvet.app.data.Song(
            id = id,
            title = title,
            artist = artist,
            album = album,
            thumb = thumb,
        )
        lastRecordedSongId = id
        runCatching { VelvetApp.library.addRecent(song) }
        runCatching { VelvetApp.sessionHistory.record(song) }
    }

    private fun handleError(error: PlaybackException) {
        val songId = exoPlayer.currentMediaItem?.mediaId ?: return
        val source = activeSourceById[songId] ?: "UNKNOWN"
        val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val httpCode = findHttpCode(error)
        val wasPlaying = exoPlayer.playWhenReady

        DiagnosticsLogger.w(
            "EngineService",
            "onPlayerError id=$songId source=$source httpCode=$httpCode code=${error.errorCodeName} posMs=$posMs",
        )

        // 1. Network loss: stay on song, block nothing, skip nothing, wait for validated network.
        val isOnline = isNetworkValidated()
        if (NetworkLossDetector.isNetworkLoss(hasValidatedNetwork = isOnline, error = error)) {
            networkWait.failed(wasPlaying)
            DiagnosticsLogger.i("EngineService", "Network lost on id=$songId; waiting for validated network")
            return
        }

        // 2. HTTP 403/410: first refusal refreshes same source; second blocks for 10 min & switches source.
        if (httpCode == 403 || httpCode == 410) {
            val refreshSame = refusals.onRefusal(songId, source)
            DiagnosticsLogger.i(
                "EngineService",
                "HTTP $httpCode on id=$songId source=$source action=${if (refreshSame) "REFRESH_SAME" else "BLOCK_10M_SWITCH"}",
            )
            val otherStream = !refreshSame
            if (failedSongs.again(songId, otherStream = otherStream)) {
                retryCurrentAt(posMs, delayMs = 0L)
                return
            }
        }

        // 3. Online network error: up to 5 retries, 2 seconds apart.
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        ) {
            val count = (networkRetriesById[songId] ?: 0) + 1
            networkRetriesById[songId] = count
            if (count <= EngineFailedSongs.MAX_NETWORK_RETRIES) {
                DiagnosticsLogger.i("EngineService", "Online network retry $count/${EngineFailedSongs.MAX_NETWORK_RETRIES} for id=$songId")
                retryCurrentAt(posMs, delayMs = EngineFailedSongs.NETWORK_RETRY_DELAY_MS)
                return
            }
        }

        // 4. Stream error: up to 2 retries with fresh resolve.
        if (failedSongs.again(songId, otherStream = false)) {
            retryCurrentAt(posMs, delayMs = 300L)
            return
        }

        // 5. Skip, or pause after 3 consecutive failed songs.
        val hasNext = exoPlayer.hasNextMediaItem()
        if (failedSongs.skip(hasNext) && hasNext) {
            DiagnosticsLogger.w("EngineService", "Skipping failed id=$songId")
            exoPlayer.seekToNextMediaItem()
            exoPlayer.prepare()
            exoPlayer.playWhenReady = wasPlaying
        } else {
            DiagnosticsLogger.w("EngineService", "Stopping after consecutive playback failures")
            exoPlayer.pause()
        }
    }

    private fun retryCurrentAt(posMs: Long, delayMs: Long) {
        retryJob?.cancel()
        retryJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            mainHandler.post {
                val idx = exoPlayer.currentMediaItemIndex
                if (idx >= 0 && idx < exoPlayer.mediaItemCount) {
                    exoPlayer.seekTo(idx, posMs)
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = true
                }
            }
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mainHandler.post {
                    if (networkWait.onNetworkBack(playRequested = false)) {
                        val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        DiagnosticsLogger.i("EngineService", "Validated network returned; resuming at posMs=$posMs")
                        exoPlayer.seekTo(posMs)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun isNetworkValidated(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun findHttpCode(error: Throwable): Int? {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is HttpDataSource.InvalidResponseCodeException) return cur.responseCode
            cur = cur.cause
            depth++
        }
        return null
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Complete stop when the user clears the app from Recents.
        retryJob?.cancel()
        retryJob = null
        checkpointJob?.cancel()
        checkpointJob = null
        networkWait.over()
        crossfader.cancel()
        runCatching { persistQueueAsync() }
        runCatching {
            exoPlayer.playWhenReady = false
            exoPlayer.pause()
            exoPlayer.stop()
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun restoreQueueIfNeeded() {
        val saved = queueStore.read() ?: run {
            // One-time import from legacy saved queue when new store is empty.
            val legacy = runCatching {
                com.velvet.app.playback.PlaybackStateManager.load(this)
            }.getOrNull() ?: return
            val historyItems = legacy.history.map { EngineSavedItem.fromSong(it, EngineOrigin.Context) }
            val currentItem = EngineSavedItem.fromSong(legacy.song, EngineOrigin.Context)
            val userItems = legacy.userQueue.map { EngineSavedItem.fromSong(it, EngineOrigin.User) }
            val upNextItems = legacy.upNext.map { EngineSavedItem.fromSong(it, EngineOrigin.Context) }
            val all = historyItems + currentItem + userItems + upNextItems
            if (all.isEmpty()) return
            EngineSavedQueue(
                items = all,
                index = historyItems.size,
                positionMs = legacy.positionMs,
                shuffle = legacy.shuffleMode.name != "OFF",
                repeatMode = when (legacy.repeatMode.name) {
                    "ONE" -> Player.REPEAT_MODE_ONE
                    "ALL" -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                },
            )
        }
        val items = saved.items.map { si ->
            val song = si.toSong()
            MediaItem.Builder()
                .setMediaId(song.id)
                .setUri("velvet://track/${song.id}")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.title)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.album)
                        .setArtworkUri(song.thumb?.let(android.net.Uri::parse))
                        .build(),
                )
                .build()
                .withEngineOrigin(si.origin)
        }
        if (items.isEmpty()) return
        exoPlayer.repeatMode = saved.repeatMode
        exoPlayer.shuffleModeEnabled = saved.shuffle
        saved.validatedShuffleOrder()?.let { order ->
            lastShuffleOrder = order.toList()
            exoPlayer.setShuffleOrder(EngineQueueShuffleOrder(order))
        }
        exoPlayer.setMediaItems(items, saved.index.coerceIn(0, items.lastIndex), saved.positionMs)
        exoPlayer.prepare()
        DiagnosticsLogger.i(
            "EngineQueue",
            "Restored queue items=${items.size} index=${saved.index} posMs=${saved.positionMs} shuffle=${saved.shuffle}",
        )
    }

    private fun snapshotQueue(): EngineSavedQueue? {
        val count = exoPlayer.mediaItemCount
        if (count == 0) return null
        val items = (0 until count).map { idx ->
            val mi = exoPlayer.getMediaItemAt(idx)
            val md = mi.mediaMetadata
            EngineSavedItem(
                id = mi.mediaId,
                title = md.title?.toString().orEmpty(),
                artist = md.artist?.toString().orEmpty(),
                thumb = md.artworkUri?.toString(),
                album = md.albumTitle?.toString(),
                origin = mi.engineOrigin(),
            )
        }
        return EngineSavedQueue(
            items = items,
            index = exoPlayer.currentMediaItemIndex.coerceIn(0, items.lastIndex),
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
            shuffle = exoPlayer.shuffleModeEnabled,
            repeatMode = exoPlayer.repeatMode,
            shuffleOrder = lastShuffleOrder,
        )
    }

    /**
     * Removes upcoming `EngineOrigin.Auto` items strictly after `currentMediaItemIndex` so turning
     * Autoplay OFF stops cleanly after the current song (or remaining User/Context songs).
     */
    private fun stripUpcomingAutoItems(p: ExoPlayer): Int {
        val curIdx = p.currentMediaItemIndex
        val count = p.mediaItemCount
        if (count <= 0 || curIdx < 0 || curIdx >= count - 1) return 0
        var removed = 0
        for (i in count - 1 downTo curIdx + 1) {
            if (p.getMediaItemAt(i).engineOrigin() == EngineOrigin.Auto) {
                p.removeMediaItem(i)
                removed++
            }
        }
        return removed
    }

    private fun persistQueueAsync() {
        val snap = snapshotQueue() ?: return
        scope.launch { queueStore.save(snap) }
    }

    private fun startPeriodicCheckpoint() {
        if (checkpointJob?.isActive == true) return
        checkpointJob = scope.launch {
            while (true) {
                delay(10_000L)
                mainHandler.post { persistQueueAsync() }
            }
        }
    }

    private fun toneRenderersFactory(
        uhq: com.velvet.app.playback.UhqUpscalerProcessor,
    ): androidx.media3.exoplayer.DefaultRenderersFactory =
        object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink {
                return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput || uhq.mode != com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(uhq))
                    .build()
            }
        }

    private fun announceAudioSession(sessionId: Int) {
        if (sessionId == announcedAudioSessionId) return
        val prev = announcedAudioSessionId
        if (prev != C.AUDIO_SESSION_ID_UNSET && prev != 0) {
            sendBroadcast(
                Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, prev)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                },
            )
        }
        announcedAudioSessionId = sessionId
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
            sendBroadcast(
                Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                },
            )
            val initialEq = VelvetApp.library.data.value.eq
            audioFxScope.launch { com.velvet.app.playback.AudioFx.attach(sessionId, initialEq) }
        } else {
            audioFxScope.launch { com.velvet.app.playback.AudioFx.release() }
        }
    }

    override fun onDestroy() {
        DiagnosticsLogger.i("EngineService", "Destroying EnginePlaybackService")
        checkpointJob?.cancel()
        checkpointJob = null
        crossfader.cancel()
        snapshotQueue()?.let { queueStore.save(it) }
        val destroyedSessionId = announcedAudioSessionId
        if (announcedAudioSessionId != C.AUDIO_SESSION_ID_UNSET && announcedAudioSessionId != 0) {
            sendBroadcast(
                Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, announcedAudioSessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                },
            )
            announcedAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        }
        audioFxScope.cancel()
        CoroutineScope(Dispatchers.IO).launch { runCatching { com.velvet.app.playback.AudioFx.releaseIfSession(destroyedSessionId) } }
        activeUhq = null
        spareUhq = null
        activeSourceById.clear()
        networkRetriesById.clear()
        bitmapLoader?.release()
        bitmapLoader = null
        retryJob?.cancel()
        networkCallback?.let { cb ->
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        if (activeInstance === this) activeInstance = null
        activeServicePlayer = null
        session?.release()
        session = null
        exoPlayer.release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_TOGGLE_LIKE = "com.velvet.app.ACTION_TOGGLE_LIKE"

        @Volatile
        internal var activeServicePlayer: ExoPlayer? = null

        @Volatile
        private var activeInstance: EnginePlaybackService? = null

        /** Cancels any in-progress crossfade immediately (used on manual next/previous). */
        internal fun cancelCrossfadeNow() {
            val svc = activeInstance ?: return
            svc.mainHandler.post { svc.crossfader.cancel() }
        }

        /** Reloads the currently playing media item at its current position (e.g. quality/Hi-Res toggle). */
        internal fun reloadCurrent() {
            val svc = activeInstance ?: return
            svc.mainHandler.post {
                val p = svc.exoPlayer
                val idx = p.currentMediaItemIndex
                val pos = p.currentPosition.coerceAtLeast(0L)
                if (idx in 0 until p.mediaItemCount) {
                    val item = p.getMediaItemAt(idx)
                    p.replaceMediaItem(idx, item)
                    p.seekTo(idx, pos)
                    p.prepare()
                }
            }
        }

        /** Triggers [EngineRadioRefill.check] on the active service's main handler. */
        internal fun requestAutoplayCheck(force: Boolean = false) {
            val svc = activeInstance ?: return
            svc.mainHandler.post { svc.radioRefill.check(force = force) }
        }

        /** Starts a fresh Song Radio or Artist Radio directly on [EnginePlaybackService]. */
        internal fun startRadio(seed: Song, isArtistRadio: Boolean): Boolean {
            val svc = activeInstance ?: return false
            svc.mainHandler.post { svc.radioRefill.startRadio(seed = seed, isArtistRadio = isArtistRadio) }
            return true
        }

        /** Clears any active manual radio mode when normal playback starts. */
        internal fun clearRadioMode() {
            val svc = activeInstance ?: return
            svc.mainHandler.post { svc.radioRefill.clearRadioMode() }
        }

        private val qualityById = ConcurrentHashMap<String, String>()

        /** Returns the live resolved quality badge label (e.g. "AAC 320K", "AAC 129K", "OPUS 142K", "OFFLINE"). */
        fun qualityOf(songId: String): String? = qualityById[songId]
    }
}
