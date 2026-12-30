package com.velvet.app.engine

import androidx.media3.session.MediaController
import com.velvet.app.data.Song

/**
 * Single minimal command contract shared by both the legacy [com.velvet.app.playback.PlaybackService]
 * and the new [EnginePlaybackService]. Expanded across Phases 2–5.
 */
interface PlaybackEngineApi {
    val name: String
    val isNewEngine: Boolean
    fun play(controller: MediaController, songs: List<Song>, startIndex: Int, positionMs: Long = 0L)
    fun togglePlay(controller: MediaController)
    fun seekTo(controller: MediaController, positionMs: Long)
    fun next(controller: MediaController)
    fun previous(controller: MediaController)
}

internal object MediaControllerEngineApi : PlaybackEngineApi {
    override val name: String
        get() = if (PlaybackEngineFlag.isNewEngineActive) "EnginePlaybackService" else "PlaybackService"

    override val isNewEngine: Boolean
        get() = PlaybackEngineFlag.isNewEngineActive

    override fun play(controller: MediaController, songs: List<Song>, startIndex: Int, positionMs: Long) {
        if (songs.isEmpty()) return
        val items = songs.map { it.toMediaItem() }
        val safeIdx = startIndex.coerceIn(0, items.lastIndex)
        controller.setMediaItems(items, safeIdx, positionMs.coerceAtLeast(0L))
        controller.prepare()
        controller.play()
    }

    override fun togglePlay(controller: MediaController) {
        if (controller.isPlaying) controller.pause() else controller.play()
    }

    override fun seekTo(controller: MediaController, positionMs: Long) {
        controller.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun next(controller: MediaController) {
        if (controller.hasNextMediaItem()) controller.seekToNextMediaItem()
    }

    override fun previous(controller: MediaController) {
        controller.seekToPrevious()
    }

    private fun Song.toMediaItem(): androidx.media3.common.MediaItem =
        androidx.media3.common.MediaItem.Builder()
            .setMediaId(id)
            .setUri("velvet://track/$id")
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setArtworkUri(thumb?.let(android.net.Uri::parse))
                    .build(),
            )
            .build()
}
