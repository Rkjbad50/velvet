package com.velvet.app.engine

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Phase 1 skeleton of VELVET's new playback engine (`com.velvet.app.engine`).
 *
 * Only runs when Developer option `New playback engine` is enabled AND the app was restarted.
 * Owns its own [ExoPlayer] and [MediaSession] with lazy per-item resolving via
 * [EngineResolvingMediaSource]. Never coexists with the legacy [com.velvet.app.playback.PlaybackService].
 */
@OptIn(UnstableApi::class)
class EnginePlaybackService : MediaSessionService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var exoPlayer: ExoPlayer
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        DiagnosticsLogger.i("EngineService", "Creating EnginePlaybackService (Phase 1 skeleton)")

        val fallbackFactory = DefaultMediaSourceFactory(this)
        val resolvingFactory = object : MediaSource.Factory by fallbackFactory {
            override fun createMediaSource(mediaItem: MediaItem): MediaSource =
                EngineResolvingMediaSource(
                    context = this@EnginePlaybackService,
                    sourceItem = mediaItem,
                    scope = scope,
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
            override fun onPlayerError(error: PlaybackException) {
                DiagnosticsLogger.w(
                    "EngineService",
                    "onPlayerError id=${exoPlayer.currentMediaItem?.mediaId} code=${error.errorCodeName}",
                )
            }
        })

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

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!exoPlayer.playWhenReady || exoPlayer.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        DiagnosticsLogger.i("EngineService", "Destroying EnginePlaybackService")
        session?.release()
        session = null
        exoPlayer.release()
        scope.cancel()
        super.onDestroy()
    }
}
