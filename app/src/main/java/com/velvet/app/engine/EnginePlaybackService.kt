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
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.playback.NetworkLossDetector
import com.velvet.app.ui.MainActivity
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refusals = EngineRefusalTracker()
    private val failedSongs = EngineFailedSongs()
    private val networkWait = EngineNetworkWait()
    private val activeSourceById = ConcurrentHashMap<String, String>()
    private val networkRetriesById = ConcurrentHashMap<String, Int>()
    private var retryJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastPlaybackState: Int = Player.STATE_IDLE

    private lateinit var exoPlayer: ExoPlayer
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        DiagnosticsLogger.i("EngineService", "Creating EnginePlaybackService (Phase 2)")

        val fallbackFactory = DefaultMediaSourceFactory(this)
        val resolvingFactory = object : MediaSource.Factory by fallbackFactory {
            override fun createMediaSource(mediaItem: MediaItem): MediaSource =
                EngineResolvingMediaSource(
                    context = this@EnginePlaybackService,
                    sourceItem = mediaItem,
                    scope = scope,
                    refusals = refusals,
                    onSourceResolved = { id, source, _ ->
                        activeSourceById[id] = source
                    },
                )
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(resolvingFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        exoPlayer.addListener(object : Player.Listener {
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
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    networkWait.over()
                    retryJob?.cancel()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handleError(error)
            }
        })

        registerNetworkCallback()

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        session = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(openApp)
            .build()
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
        if (!exoPlayer.playWhenReady || exoPlayer.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        DiagnosticsLogger.i("EngineService", "Destroying EnginePlaybackService")
        retryJob?.cancel()
        networkCallback?.let { cb ->
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        session?.release()
        session = null
        exoPlayer.release()
        scope.cancel()
        super.onDestroy()
    }
}
