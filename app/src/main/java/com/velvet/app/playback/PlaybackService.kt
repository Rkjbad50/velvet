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
import androidx.media3.datasource.cache.ContentMetadata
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
    private lateinit var mediaCacheDataSourceFactory: CacheDataSource.Factory
    private lateinit var sharedMediaSourceFactory: DefaultMediaSourceFactory
    private val requestNumber = AtomicLong()

    // True overlapping dual-deck Crossfade sharing primary `exo.audioSessionId` so
    // ULT Bass, EQ, Virtualizer, LoudnessEnhancer & UHQ stay 100% active on BOTH decks.
    // The secondary deck is pre-warmed 4.5s early and released immediately after handoff (0 idle RAM).
    @Volatile private var crossfadeSeconds: Int = 0
    @Volatile private var crossfadeStyle: CrossfadeStyle = CrossfadeStyle.SMOOTH
    private var crossfadeWatchJob: Job? = null
    private var crossfadeRampJob: Job? = null
    private var crossfadeDeck: ExoPlayer? = null
    private var crossfadeDeckMediaId: String? = null
    private var crossfadeDeckUhq: UhqUpscalerProcessor? = null
    private val renditionPin = RenditionPin()
    private val renditionStore by lazy { getSharedPreferences("stream_renditions", Context.MODE_PRIVATE) }
    private var crossfadeArmedForMediaId: String? = null
    @Volatile private var crossfadeActive: Boolean = false
    @Volatile private var crossfadeHandingOff: Boolean = false

    private var failuresInARow = 0
    private val sameSourceRefreshedIds = HashSet<String>()
    @Volatile private var pendingNetworkWaitMediaId: String? = null
    @Volatile private var pendingNetworkWaitPositionMs: Long = 0L
    private var networkWaitCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var announcedSessionId = C.AUDIO_SESSION_ID_UNSET
    private val healingLadder = PlaybackHealingLadder()
    private var uhqUpscaler = UhqUpscalerProcessor()
    @Volatile private var gaplessEnabled: Boolean = true
    private var gaplessPauseJob: Job? = null
    private var transientRetryJob: Job? = null
    private var playbackGeneration: Long = 0L
    private var lastCustomLayoutSongId: String? = null
    private var lastCustomLayoutLiked: Boolean? = null

    /** Release resources under Android memory pressure */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AudioFx.release()
        // Disk cache is LRU-bounded (SimpleCache evictor); nothing to clear in memory here.
        if (gaplessPauseJob?.isActive == true && ::exo.isInitialized) {
            exo.play()
        }
        gaplessPauseJob?.cancel()
        gaplessPauseJob = null
    }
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

        // Local-first caching pipeline:
        // 1) Outer wrapper checks local downloads (0ms, no network), resolves the rendition BEFORE
        //    CacheDataSource opens, rejects mid-stream switches, and sets "v4:$id:$rendition".
        // 2) CacheDataSource serves contiguous cached bytes from SimpleCache BEFORE any network call.
        // 3) Inner ResolvingDataSource resolves the real stream URL ONLY on cache miss and verifies
        //    the rendition still matches the cache key.
        val okHttpFactory = OkHttpDataSource.Factory(VelvetApp.http)
        val chunkedFactory = androidx.media3.datasource.DataSource.Factory {
            ChunkedRangeDataSource(okHttpFactory.createDataSource())
        }
        val upstreamResolving = ResolvingDataSource.Factory(chunkedFactory) { spec ->
            resolveUpstream(spec)
        }
        val cached = CacheDataSource.Factory()
            .setCache(cache(this))
            .setUpstreamDataSourceFactory(upstreamResolving)
            .setCacheKeyFactory { spec -> spec.key ?: spec.uri.toString() }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        mediaCacheDataSourceFactory = cached
        val fileDataSourceFactory = androidx.media3.datasource.FileDataSource.Factory()
        val offlineDownloads = com.velvet.app.playback.downloads.VelvetDownloads.get(this, VelvetApp.http)
        val offlineCacheFactory = CacheDataSource.Factory()
            .setCache(offlineDownloads.cache)
            .setUpstreamDataSourceFactory(null)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
        val routed = DefaultDataSource.Factory(this, cached)
        val localDownloadCheck = androidx.media3.datasource.DataSource.Factory {
            val netSource = routed.createDataSource()
            val fileSource = fileDataSourceFactory.createDataSource()
            val offlineSource = offlineCacheFactory.createDataSource()
            object : androidx.media3.datasource.DataSource {
                private var active: androidx.media3.datasource.DataSource = netSource
                override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
                    netSource.addTransferListener(transferListener)
                    fileSource.addTransferListener(transferListener)
                    offlineSource.addTransferListener(transferListener)
                }
                override fun open(dataSpec: DataSpec): Long {
                    if (dataSpec.uri.scheme == SONG_SCHEME) {
                        val id = dataSpec.uri.lastPathSegment?.takeIf(::isValidVideoId)
                        // 1. New Media3 offline download cache (NoOpCacheEvictor, read-only)
                        if (id != null && offlineDownloads.isDownloaded(id)) {
                            active = offlineSource
                            return offlineSource.open(
                                dataSpec.buildUpon()
                                    .setUri(Uri.parse("velvet://track/$id"))
                                    .setKey(id)
                                    .setHttpMethod(DataSpec.HTTP_METHOD_GET)
                                    .setHttpBody(null)
                                    .setHttpRequestHeaders(emptyMap())
                                    .build(),
                            )
                        }
                        // 2. Legacy filesDir/downloads/<id> (kept intact for backwards compatibility)
                        val local = id?.let { VelvetApp.downloads.fileFor(it) }
                        if (local != null) {
                            active = fileSource
                            return fileSource.open(
                                dataSpec.buildUpon()
                                    .setUri(Uri.fromFile(local))
                                    .setKey(null)
                                    .setHttpMethod(DataSpec.HTTP_METHOD_GET)
                                    .setHttpBody(null)
                                    .setHttpRequestHeaders(emptyMap())
                                    .build(),
                            )
                        }
                    }
                    // 3. Streaming cache -> network
                    active = netSource
                    return netSource.open(
                        if (dataSpec.uri.scheme == SONG_SCHEME) {
                            val id = dataSpec.uri.lastPathSegment?.takeIf(::isValidVideoId)
                            if (id != null) {
                                val rendition = cacheRenditionFor(id)
                                if (!renditionPin.admit(id, rendition, dataSpec.position)) {
                                    throw IOException("Rendition changed mid-stream for $id")
                                }
                                dataSpec.buildUpon().setKey(StreamCacheKeys.key(id, rendition)).build()
                            } else {
                                dataSpec
                            }
                        } else {
                            dataSpec
                        },
                    )
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active.read(buffer, offset, length)
                override fun getUri(): Uri? = active.uri
                override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders
                override fun close() = active.close()
            }
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(localDownloadCheck)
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
                crossfadeDeckUhq?.mode = mode
                crossfadeSeconds = eq.crossfadeSeconds.coerceIn(0, 12)
                crossfadeStyle = CrossfadeStyle.fromId(eq.crossfadeStyle)
                if (crossfadeSeconds == 0 && crossfadeActive) {
                    cancelCrossfade(restoreVolume = true)
                }
                audioFxScope.launch { AudioFx.apply(eq) }
            }
        }
        startCrossfadeWatcher()
        scope.launch(Dispatchers.IO) {
            runCatching {
                val c = cache(this@PlaybackService)
                c.keys.toList().filter { it.startsWith("v3:") }.forEach { c.removeResource(it) }
            }.onFailure { err ->
                DiagnosticsLogger.w("PlaybackService", "Legacy v3 cache cleanup failed: ${err.message}")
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
        cancelNetworkWait()
        serviceCheckpointScheduler.stop()
        persistCurrentState()
        transientRetryJob?.cancel()
        transientRetryJob = null
        gaplessPauseJob?.cancel()
        gaplessPauseJob = null
        crossfadeWatchJob?.cancel()
        crossfadeWatchJob = null
        cancelCrossfade(restoreVolume = false, reason = "onDestroy")
        val destroyedSessionId = announcedSessionId
        scope.cancel()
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
            contextTitle = PlayerConnection.currentPlaybackContext?.title,
            contextType = PlayerConnection.currentPlaybackContext?.type?.name,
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

    private fun hintFor(id: String) =
        PlayerConnection.current?.takeIf { it.id == id }
            ?: PlayerConnection.queueManager.upNext.find { it.song.id == id }?.song
            ?: PlayerConnection.queueManager.userQueue.find { it.song.id == id }?.song
            ?: PlayerConnection.queueManager.history.find { it.id == id }

    private fun renditionName(s: StreamResolver.Resolved) =
        StreamCacheKeys.clean(s.rendition.ifBlank { "${s.clientId}_${s.quality}" })

    /** Loader thread. Chooses the rendition BEFORE CacheDataSource opens. */
    private fun cacheRenditionFor(id: String): String {
        val stored = renditionStore.getString(id, null)
        if (stored != null) {
            val c = cache(this)
            val k = StreamCacheKeys.key(id, stored)
            val len = ContentMetadata.getContentLength(c.getContentMetadata(k))
            if (len > 0 && c.isCached(k, 0, len)) return stored
        }
        val fresh = try {
            renditionName(StreamResolver.resolve(id, hintFor(id)))
        } catch (e: IOException) {
            return stored ?: throw e
        }
        if (stored != null && stored != fresh) {
            DiagnosticsLogger.i("SourceSwitch", "videoId=$id oldRendition=$stored newRendition=$fresh posMs=${if (::exo.isInitialized) exo.currentPosition else 0L}")
        }
        renditionStore.edit().putString(id, fresh).apply()
        return fresh
    }

    /** Runs on ExoPlayer's loader thread ONLY on SimpleCache miss (cached/offline tracks never call this). */
    private fun resolveUpstream(spec: DataSpec): DataSpec {
        if (spec.uri.scheme != SONG_SCHEME) return spec
        val id = spec.uri.lastPathSegment?.takeIf(::isValidVideoId) ?: throw IOException("Invalid song")

        val stream = try {
            StreamResolver.resolve(id, hintFor(id))
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Couldn't load stream for $id", e)
        }
        val expected = StreamCacheKeys.renditionOf(spec.key, id)
        if (expected != null && expected != renditionName(stream)) {
            throw IOException("Rendition changed mid-stream for $id")
        }
        // Keep UHQ Upscaler source-aware using the resolved stream bitrate
        Regex("""(\d+)\s*K""", RegexOption.IGNORE_CASE)
            .find(stream.quality)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?.let { kbps ->
                uhqUpscaler.sourceBitrateKbps = kbps
            }
        // Use POST [0x78, 0] only for NewPipe URLs; ANDROID_VR / VisionOS use plain HTTP GET
        val sep = if ('?' in stream.url) "&" else "?"
        val builder = spec.buildUpon()
            .setUri(stream.url + sep + "rn=" + requestNumber.incrementAndGet())
            .setHttpRequestHeaders(spec.httpRequestHeaders + stream.headers)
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

    private fun buildLoadControl(): DefaultLoadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(45_000, 120_000, 1_500, 3_500)
            .setTargetBufferBytes(16 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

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
            .setLoadControl(buildLoadControl())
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
        val likeButton = CommandButton.Builder(
            if (isLiked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED,
        )
            .setSessionCommand(likeCommand)
            .setIconResId(if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
            .setDisplayName(if (isLiked) "Unlike" else "Like")
            .setEnabled(true)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
        // Android 13+ system media controls read media button preferences; keep custom layout
        // for older/other controllers and the legacy notification fallback.
        sess.setMediaButtonPreferences(listOf(likeButton))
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
            cancelNetworkWait()
            // Unconditionally reset armed crossfade id on every track transition (repeat / duplicate / scrub-back safe)
            crossfadeArmedForMediaId = null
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
            StreamResolver.rememberSongHint(newSong)
            VelvetApp.eventRecorderOrNull()?.onMediaItemTransitionInService(
                newSong = newSong,
                transitionReason = transitionName,
                repeatModeLabel = repeatLabel,
                outgoingPositionMs = exo.currentPosition.coerceAtLeast(0L),
                outgoingDurationMs = exo.duration.coerceAtLeast(0L),
                isPlayingNow = exo.isPlaying,
            )
            failuresInARow = 0
            sameSourceRefreshedIds.remove(newSong.id)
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
                    if (::exo.isInitialized && !gaplessEnabled) {
                        // If a transient resolve/load error moved the player to IDLE during the
                        // intentional gap, prepare before resuming so playback doesn't get stuck.
                        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
                        exo.play()
                    }
                }
            }
            // Safety: never let an interrupted crossfade leave primary volume attenuated on a new track
            if (!crossfadeActive && !crossfadeHandingOff && exo.volume < 0.999f) {
                exo.volume = 1f
            }
            updateLikeButton()
            serviceCheckpointScheduler.scheduleDebounced()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && crossfadeActive && !crossfadeHandingOff) {
                cancelCrossfade(restoreVolume = true, reason = "seek")
            } else if (reason == Player.DISCONTINUITY_REASON_SEEK && !crossfadeActive && exo.volume < 0.999f) {
                exo.volume = 1f
            }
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
                    sameSourceRefreshedIds.remove(id)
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
                        val endedSong = exo.currentMediaItem?.toSong()
                        DiagnosticsLogger.i("QueueEnded", "source=PlaybackService seed=${endedSong?.id} t=${System.currentTimeMillis()}")
                        PlayerConnection.onQueueExhaustedAutoplay(endedSong)
                    }
                }
                else -> Unit
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                DiagnosticsLogger.i("PauseReason", "playWhenReady=false reason=$reason id=${exo.currentMediaItem?.mediaId}")
                transientRetryJob?.cancel()
                transientRetryJob = null
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    cancelNetworkWait()
                }
                if (crossfadeActive && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    cancelCrossfade(restoreVolume = true, reason = "playWhenReady=false($reason)")
                }
            }
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) SleepTimer.onSongEndPause()
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    private fun handleError(error: PlaybackException) {
        if (crossfadeActive) {
            cancelCrossfade(restoreVolume = true, reason = "playerError")
        }
        val id = exo.currentMediaItem?.mediaId ?: return

        // Step 1: Never blame, invalidate, evict, or skip the source when the user's network is down.
        if (NetworkLossDetector.isNetworkLoss(hasValidatedNetwork(), error)) {
            DiagnosticsLogger.i("NetworkLoss", "Pausing retries until network returns: videoId=$id posMs=${exo.currentPosition}")
            toast("No connection — will resume when online")
            awaitNetworkAndResume(id, exo.currentPosition.coerceAtLeast(0L))
            return
        }

        VelvetApp.eventRecorderOrNull()?.onTrackPlaybackError(id)
        healingLadder.selfHealingEnabled = VelvetApp.library.data.value.selfHealingEnabled
        failuresInARow++
        LastErrorTracker.record(error, videoId = id)

        val httpCode = generateSequence(error.cause) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()?.responseCode
        DiagnosticsLogger.w(
            "PlaybackService",
            "onPlayerError: videoId=$id, client=${StreamResolver.peek(id)?.clientId ?: "unknown"}, " +
                "httpCode=${httpCode ?: "none"}, posMs=${exo.currentPosition}, errorCode=${error.errorCodeName}, " +
                "playbackState=${exo.playbackState}, playWhenReady=${exo.playWhenReady}, " +
                "cause=${error.cause?.javaClass?.simpleName}"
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
                            // Gapless-off inserts a short intentional pause on AUTO transitions.
                            // Don't treat that temporary pause as a user pause, otherwise a
                            // transient Saavn->YT resolve error can leave playback stuck.
                            val pausedByGaplessGap = gaplessPauseJob?.isActive == true
                            if (!pausedByGaplessGap) {
                                DiagnosticsLogger.i("SelfHealing", "Transient retry aborted: playback was paused by user")
                                return@withContext
                            }
                            DiagnosticsLogger.i("SelfHealing", "Transient retry continuing despite temporary gapless pause")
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
                val currentSong = exo.currentMediaItem?.toSong()
                val isFirstExpiredLink = shouldRefreshSameSource(httpCode, failedId in sameSourceRefreshedIds)
                if (isFirstExpiredLink) sameSourceRefreshedIds.add(failedId)
                transientRetryJob?.cancel()
                transientRetryJob = scope.launch {
                    withContext(Dispatchers.IO) {
                        if (isFirstExpiredLink) {
                            val prevRendition = StreamResolver.peek(failedId)?.rendition
                            StreamResolver.refreshSameSource(failedId)
                            val newRendition = runCatching {
                                StreamResolver.resolve(failedId, currentSong).rendition
                            }.getOrNull()
                            if (shouldEvictOnRefresh(prevRendition, newRendition)) {
                                evictCacheForVideoBlocking(failedId)
                            }
                            DiagnosticsLogger.i(
                                "SelfHealing",
                                "First ${httpCode ?: "expired"} refresh same source for $failedId (prev=$prevRendition new=$newRendition)",
                            )
                        } else {
                            // Evict corrupt cache chunks FIRST on IO so reloadQueue never re-reads broken bytes
                            StreamResolver.invalidate(failedId)
                            evictCacheForVideoBlocking(failedId)
                        }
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
                DiagnosticsLogger.w("PauseReason", "circuit_breaker")
                exo.pause()
                healingLadder.reset()
                if (decision.showBanner) {
                    PlayerConnection.showStreamingBrokenBanner(decision.bannerMessage)
                }
            }
        }
    }

    private fun hasValidatedNetwork(): Boolean {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun cancelNetworkWait() {
        pendingNetworkWaitMediaId = null
        pendingNetworkWaitPositionMs = 0L
        val cb = networkWaitCallback ?: return
        networkWaitCallback = null
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        runCatching { cm?.unregisterNetworkCallback(cb) }
    }

    private fun awaitNetworkAndResume(mediaId: String, positionMs: Long) {
        pendingNetworkWaitMediaId = mediaId
        pendingNetworkWaitPositionMs = positionMs
        if (networkWaitCallback != null) return
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                tryResumeAfterNetworkReturn()
            }
            override fun onCapabilitiesChanged(
                network: android.net.Network,
                networkCapabilities: android.net.NetworkCapabilities,
            ) {
                if (networkCapabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    tryResumeAfterNetworkReturn()
                }
            }
        }
        networkWaitCallback = cb
        val req = android.net.NetworkRequest.Builder()
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun tryResumeAfterNetworkReturn() {
        if (!hasValidatedNetwork()) return
        val targetId = pendingNetworkWaitMediaId ?: return
        val targetPos = pendingNetworkWaitPositionMs
        scope.launch(Dispatchers.Main) {
            if (pendingNetworkWaitMediaId != targetId) return@launch
            if (!::exo.isInitialized) return@launch
            if (exo.currentMediaItem?.mediaId != targetId || !exo.playWhenReady) {
                cancelNetworkWait()
                return@launch
            }
            DiagnosticsLogger.i("NetworkLoss", "Network restored; resuming videoId=$targetId at posMs=$targetPos")
            cancelNetworkWait()
            if (targetPos > 0L && kotlin.math.abs(exo.currentPosition - targetPos) > 1_000L) {
                exo.seekTo(targetPos)
            }
            exo.prepare()
            exo.play()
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
    private fun buildCrossfadeDeckPlayer(mediaSourceFactory: DefaultMediaSourceFactory): Pair<ExoPlayer, UhqUpscalerProcessor> {
        val deckUhq = UhqUpscalerProcessor().apply {
            mode = UhqUpscalerProcessor.Mode.fromId(VelvetApp.library.data.value.eq.uhqMode)
            sourceBitrateKbps = uhqUpscaler.sourceBitrateKbps
        }
        val audioSession = if (::exo.isInitialized) exo.audioSessionId else C.AUDIO_SESSION_ID_UNSET
        val p = ExoPlayer.Builder(this, toneRenderersFactory(deckUhq))
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // Never steal audio focus from primary `exo` during blend!
                false,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(buildLoadControl())
            .build()
        if (audioSession != C.AUDIO_SESSION_ID_UNSET && audioSession > 0) {
            runCatching { p.audioSessionId = audioSession }
        }
        p.volume = 0f
        return p to deckUhq
    }

    private fun releaseCrossfadeDeck() {
        val d = crossfadeDeck ?: return
        crossfadeDeck = null
        crossfadeDeckMediaId = null
        crossfadeDeckUhq = null
        runCatching {
            d.playWhenReady = false
            d.stop()
            d.clearMediaItems()
            d.release()
        }
    }

    private fun ensureCrossfadeDeckPrepared(nextItem: androidx.media3.common.MediaItem) {
        if (!::sharedMediaSourceFactory.isInitialized) return
        if (crossfadeDeck != null && crossfadeDeckMediaId == nextItem.mediaId) return
        // Ping-pong reuse: avoid ExoPlayer.Builder().build() on every track change (main-thread stall fix)
        val deck: ExoPlayer
        val deckUhq: UhqUpscalerProcessor
        val existing = crossfadeDeck
        if (existing != null) {
            deck = existing
            deckUhq = crossfadeDeckUhq ?: uhqUpscaler
            runCatching {
                deck.playWhenReady = false
                deck.stop()
                deck.clearMediaItems()
            }
            if (::exo.isInitialized && exo.audioSessionId != C.AUDIO_SESSION_ID_UNSET && exo.audioSessionId > 0) {
                runCatching { deck.audioSessionId = exo.audioSessionId }
            }
            android.util.Log.i("Crossfade", "Reusing incoming deck for ${nextItem.mediaId} (sharedSession=${deck.audioSessionId})")
        } else {
            val built = buildCrossfadeDeckPlayer(sharedMediaSourceFactory)
            deck = built.first
            deckUhq = built.second
            crossfadeDeck = deck
            crossfadeDeckUhq = deckUhq
            android.util.Log.i("Crossfade", "Pre-warming incoming deck for ${nextItem.mediaId} (sharedSession=${deck.audioSessionId})")
        }
        crossfadeDeckMediaId = nextItem.mediaId
        deck.setMediaItem(nextItem)
        deck.volume = 0f
        deck.playWhenReady = false
        deck.prepare()
    }

    private fun startCrossfadeWatcher() {
        crossfadeWatchJob?.cancel()
        crossfadeWatchJob = scope.launch {
            while (isActive) {
                delay(100L)
                val sec = crossfadeSeconds
                if (sec <= 0 || crossfadeActive || !::exo.isInitialized) continue
                if (!exo.isPlaying || exo.playbackState != Player.STATE_READY) continue
                if (SleepTimer.state.value is SleepTimer.State.EndOfSong) continue
                if (exo.repeatMode == Player.REPEAT_MODE_ONE) continue
                val nextIdx = exo.nextMediaItemIndex
                if (nextIdx == C.INDEX_UNSET) {
                    if (crossfadeDeck != null) releaseCrossfadeDeck()
                    continue
                }
                val dur = exo.duration
                if (dur <= 0L || dur == C.TIME_UNSET) continue
                val pos = exo.currentPosition
                val remaining = dur - pos
                val fadeMs = sec * 1000L
                val curItem = exo.currentMediaItem ?: continue
                if (curItem.mediaId == crossfadeArmedForMediaId) continue
                val effectiveFadeMs = minOf(fadeMs, dur / 2L).coerceAtLeast(1_500L)
                val prewarmLeadMs = effectiveFadeMs + 4_500L
                val nextItem = runCatching { exo.getMediaItemAt(nextIdx) }.getOrNull() ?: continue

                // 1) Pre-buffer Song B silently 4.5s before the overlap window opens
                if (remaining in (effectiveFadeMs + 1L)..prewarmLeadMs) {
                    ensureCrossfadeDeckPrepared(nextItem)
                }

                // 2) Start TRUE overlapping dual-deck crossfade at exact remaining <= effectiveFadeMs
                if (remaining in 120L..effectiveFadeMs) {
                    crossfadeArmedForMediaId = curItem.mediaId
                    ensureCrossfadeDeckPrepared(nextItem)
                    android.util.Log.i(
                        "Crossfade",
                        "Armed dual-deck ${curItem.mediaId} -> ${nextItem.mediaId} remaining=${remaining}ms fadeMs=${effectiveFadeMs}ms style=${crossfadeStyle.id}",
                    )
                    beginCrossfade(curItem, nextItem, effectiveFadeMs, crossfadeStyle)
                }
            }
        }
    }

    /**
     * Real overlapping dual-deck Crossfade sharing primary `exo.audioSessionId`:
     * Song A (`exo`) and Song B (`crossfadeDeck`) blend simultaneously across [fadeDurationMs]
     * using equal-power/linear/bass-swap curves, with ULT Bass / EQ / UHQ active on both.
     */
    private fun beginCrossfade(
        outgoingItem: androidx.media3.common.MediaItem,
        incomingItem: androidx.media3.common.MediaItem,
        fadeDurationMs: Long,
        style: CrossfadeStyle,
    ) {
        crossfadeRampJob?.cancel()
        crossfadeActive = true
        crossfadeHandingOff = false

        crossfadeRampJob = scope.launch {
            var swapped = false
            try {
                val deck = crossfadeDeck
                if (deck == null || crossfadeDeckMediaId != incomingItem.mediaId) {
                    android.util.Log.w("Crossfade", "Incoming deck missing for ${incomingItem.mediaId}")
                    return@launch
                }

                // Give pre-warmed deck up to 2s to reach STATE_READY if network was slow
                var waitedMs = 0L
                while (isActive && crossfadeActive && waitedMs < 2_000L && deck.playbackState == Player.STATE_BUFFERING) {
                    delay(20L)
                    waitedMs += 20L
                }
                if (!isActive || !crossfadeActive) return@launch
                if (exo.currentMediaItem?.mediaId != outgoingItem.mediaId) return@launch
                if (deck.playbackState != Player.STATE_READY || deck.playerError != null) {
                    DiagnosticsLogger.w(
                        "Crossfade",
                        "Deck not ready for ${incomingItem.mediaId}: state=${deck.playbackState} error=${deck.playerError?.errorCodeName}",
                    )
                    return@launch
                }

                // Start Song B simultaneously at volume 0 while Song A is still playing at 1.0
                deck.volume = 0f
                deck.playWhenReady = true
                deck.play()

                val remAtStart = (exo.duration - exo.currentPosition).coerceAtLeast(600L)
                val actualBlendMs = minOf(fadeDurationMs, remAtStart).coerceAtLeast(600L)
                android.util.Log.i(
                    "Crossfade",
                    "Blending OVERLAP ${actualBlendMs}ms (${style.id}) ${outgoingItem.mediaId} -> ${incomingItem.mediaId}",
                )

                val blendStartMs = android.os.SystemClock.elapsedRealtime()
                while (isActive && crossfadeActive) {
                    if (deck.playerError != null) return@launch
                    if (exo.currentMediaItem?.mediaId != outgoingItem.mediaId) break
                    val elapsed = (android.os.SystemClock.elapsedRealtime() - blendStartMs).coerceAtLeast(0L)
                    val progress = (elapsed.toFloat() / actualBlendMs.toFloat()).coerceIn(0f, 1f)
                    val gains = CrossfadeCurve.gains(progress, style)
                    exo.volume = gains.outgoing.coerceIn(0f, 1f)
                    deck.volume = gains.incoming.coerceIn(0f, 1f)
                    if (progress >= 1f) break
                    delay(16L)
                }
                if (!isActive || !crossfadeActive) return@launch
                if (deck.playerError != null || deck.playbackState != Player.STATE_READY) return@launch

                // ZERO-SEEK DECK SWAP: `incoming` is ALREADY playing uninterrupted PCM at volume 1.0!
                // Attach surrounding queue items WITHOUT touching the playing item, swap `exo` &
                // `MediaSession.player`, and release the old outgoing deck. ZERO pause, ZERO restart,
                // ZERO repeated word, and ULT Bass / EQ / UHQ remain 100% locked on the same audioSessionId!
                crossfadeHandingOff = true
                val outgoing = exo
                // Prefer exact `outgoing.nextMediaItemIndex` so duplicate songs in userQueue/upNext
                // NEVER match an earlier slot index.
                val nextIdx = outgoing.nextMediaItemIndex
                val incomingIdx = if (
                    nextIdx != C.INDEX_UNSET &&
                    runCatching { outgoing.getMediaItemAt(nextIdx).mediaId }.getOrNull() == incomingItem.mediaId
                ) {
                    nextIdx
                } else {
                    (0 until outgoing.mediaItemCount).firstOrNull {
                        runCatching { outgoing.getMediaItemAt(it).mediaId }.getOrNull() == incomingItem.mediaId
                    } ?: -1
                }
                val beforeItems = if (incomingIdx > 0) {
                    (0 until incomingIdx).mapNotNull { runCatching { outgoing.getMediaItemAt(it) }.getOrNull() }
                } else {
                    emptyList()
                }
                val afterItems = if (incomingIdx >= 0 && incomingIdx + 1 < outgoing.mediaItemCount) {
                    ((incomingIdx + 1) until outgoing.mediaItemCount).mapNotNull { runCatching { outgoing.getMediaItemAt(it) }.getOrNull() }
                } else {
                    emptyList()
                }
                val prevRepeat = outgoing.repeatMode
                val prevShuffle = outgoing.shuffleModeEnabled

                // Populate queue around the LIVE playing incoming item (index 0) BEFORE swapping session
                if (beforeItems.isNotEmpty()) deck.addMediaItems(0, beforeItems)
                if (afterItems.isNotEmpty()) deck.addMediaItems(afterItems)
                deck.repeatMode = prevRepeat
                deck.shuffleModeEnabled = prevShuffle
                deck.volume = 1f

                // Record swap grace window so downstream QueueExoAdapter NEVER calls setMediaItems(..., 0L)
                // during MediaController / userQueue reconciliation!
                lastCrossfadeSwappedId = incomingItem.mediaId
                lastCrossfadeSwapAtMs = android.os.SystemClock.elapsedRealtime()

                // Detach old deck listener cleanly and swap primary references atomically
                outgoing.removeListener(listener)
                outgoing.volume = 0f
                val outgoingUhq = uhqUpscaler
                val incomingUhq = crossfadeDeckUhq ?: uhqUpscaler
                crossfadeDeck = null
                crossfadeDeckMediaId = null
                crossfadeDeckUhq = null

                deck.addListener(listener)
                uhqUpscaler = incomingUhq
                exo = deck
                player = deck
                session?.player = deck
                crossfadeArmedForMediaId = null
                swapped = true
                // Sync UI / recents / history / queue / prefetch seamlessly
                listener.onMediaItemTransition(deck.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)

                // Reuse outgoing ExoPlayer as the next crossfade deck (ping-pong) instead of releasing on main thread
                runCatching {
                    outgoing.playWhenReady = false
                    outgoing.stop()
                    outgoing.clearMediaItems()
                    outgoing.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                            .build(),
                        false,
                    )
                    crossfadeDeck = outgoing
                    crossfadeDeckUhq = outgoingUhq
                    crossfadeDeckMediaId = null
                }.onFailure {
                    runCatching { outgoing.release() }
                }
                // CRITICAL: re-enable Android Audio Focus handling on the new primary deck
                // AFTER releasing outgoing so VELVET pauses immediately when YouTube/Spotify plays!
                runCatching {
                    deck.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                            .build(),
                        true,
                    )
                }
                android.util.Log.i(
                    "Crossfade",
                    "Zero-seek DECK SWAP completed -> ${incomingItem.mediaId} pos=${deck.currentPosition}ms idx=$incomingIdx session=${deck.audioSessionId}",
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Crossfade", "Dual-deck crossfade aborted cleanly", e)
            } finally {
                crossfadeHandingOff = false
                if (::exo.isInitialized) exo.volume = 1f
                if (!swapped && crossfadeDeck != null) releaseCrossfadeDeck()
                crossfadeActive = false
            }
        }
    }

    private fun cancelCrossfade(restoreVolume: Boolean, reason: String = "manual") {
        if (crossfadeActive || crossfadeRampJob?.isActive == true || crossfadeDeck != null) {
            android.util.Log.i("Crossfade", "Cancelled ($reason)")
        }
        crossfadeRampJob?.cancel()
        crossfadeRampJob = null
        crossfadeActive = false
        crossfadeHandingOff = false
        releaseCrossfadeDeck()
        if (restoreVolume && ::exo.isInitialized) {
            exo.volume = 1f
        }
    }

    /** Prefetches ONLY stream URL metadata (zero partial byte seams in SimpleCache). */
    private fun prefetchUpcoming() {
        if (!::exo.isInitialized) return
        val curIdx = exo.currentMediaItemIndex
        val total = exo.mediaItemCount
        if (curIdx < 0 || total <= 1) return

        val nextSongs = ((curIdx + 1) until minOf(total, curIdx + 1 + StreamResolver.UPCOMING_PREFETCH_COUNT))
            .map { exo.getMediaItemAt(it).toSong() }
            .filter { it.id.isNotBlank() }
        if (nextSongs.isEmpty()) return
        StreamResolver.rememberSongHints(nextSongs)

        val nextIds = nextSongs.map { it.id }
        StreamResolver.prefetchUpcoming(
            videoIds = nextIds,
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
        private const val CACHE_KEY_VERSION = StreamCacheKeys.VERSION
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

        @Volatile private var lastCrossfadeSwappedId: String? = null
        @Volatile private var lastCrossfadeSwapAtMs: Long = 0L

        /** True briefly after a zero-seek deck swap so downstream sync never restarts the live track at 0:00. */
        fun isWithinCrossfadeSwapGrace(mediaId: String?): Boolean {
            if (mediaId.isNullOrBlank()) return false
            if (mediaId != lastCrossfadeSwappedId) return false
            val elapsed = android.os.SystemClock.elapsedRealtime() - lastCrossfadeSwapAtMs
            return elapsed in 0L..2_000L
        }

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
            val exactKey = "$CACHE_KEY_VERSION:$videoId"
            runCatching {
                cacheRef.keys.toList()
                    .filter { it == exactKey || it.startsWith("$exactKey:") }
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
            val activeKey = player?.currentMediaItem?.mediaId
                ?.takeIf { it.isNotBlank() }
                ?.let { "$CACHE_KEY_VERSION:$it" }
            cacheExecutor.execute {
                runCatching {
                    cacheRef.keys.toList()
                        .filter { activeKey == null || (it != activeKey && !it.startsWith("$activeKey:")) }
                        .forEach { key -> cacheRef.removeResource(key) }
                }
            }
        }

        /** Invalidate current song stream + evict corrupt cache chunks and reload/retry playback immediately. */
        fun reResolveAndRetryCurrent() {
            val p = player ?: return
            val currentId = p.currentMediaItem?.mediaId
            if (currentId != null) {
                StreamResolver.invalidate(currentId)
                evictCacheForVideo(currentId)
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
                    val currentRendition = StreamResolver.peek(currentItem.mediaId)?.rendition ?: "unknown"
                    DiagnosticsLogger.i("SourceSwitch", "reloadQueue videoId=${currentItem.mediaId} rendition=$currentRendition posMs=$position resume=$resume")
                    p.removeMediaItem(index)
                    p.addMediaItem(index, currentItem)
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
