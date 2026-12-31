package com.velvet.app.playback

import androidx.media3.common.Player
import com.velvet.app.engine.EngineOrigin
import com.velvet.app.engine.engineOrigin
import com.velvet.app.engine.withEngineOrigin

/**
 * Single adapter between [QueueState] and ExoPlayer.
 *
 * Principle:
 * ExoPlayer is strictly a downstream view of [QueueState], never the source of truth.
 * Changes apply minimal diffs (add/remove future media items) without interrupting
 * the currently playing item (no seek, no pause, no restart).
 */
object QueueExoAdapter {
    /**
     * Updates upcoming (not currently playing) ExoPlayer MediaItems in-place when enriched track
     * artwork or metadata arrives asynchronously, avoiding any interruption to active audio.
     */
    fun refreshUpcomingMetadata(
        player: Player,
        upcomingSongs: List<com.velvet.app.data.Song>,
        fallbackAlbumArt: String? = null,
    ) {
        val curIdx = player.currentMediaItemIndex
        if (curIdx < 0 || curIdx >= player.mediaItemCount) return
        val byId = upcomingSongs.associateBy { it.id }
        val maxIdx = player.mediaItemCount
        for (idx in (curIdx + 1) until maxIdx) {
            val existing = player.getMediaItemAt(idx)
            val updated = byId[existing.mediaId] ?: continue
            val resolvedThumb = CoverArtResolver.resolveTrackArtworkUrl(
                trackArtworkUrl = updated.thumb,
                albumArtworkUrl = fallbackAlbumArt,
                placeholderUrl = "https://i.ytimg.com/vi/${updated.id}/hqdefault.jpg",
            )
            val currentUri = existing.mediaMetadata.artworkUri?.toString()
            if (resolvedThumb != null && resolvedThumb != currentUri) {
                player.replaceMediaItem(
                    idx,
                    updated.toMediaItem(fallbackAlbumArt = fallbackAlbumArt, includeArtwork = true)
                        .withEngineOrigin(existing.engineOrigin()),
                )
            }
        }
    }

    /**
     * Diffs [state] against [player] and synchronizes media items downstream.
     */
    fun syncToExoPlayer(
        player: Player,
        state: QueueState,
        playlistStart: PlaylistStart? = null,
        isRadio: Boolean = false,
        autoPlay: Boolean = true,
        startPositionMs: Long = 0L,
        fallbackAlbumArt: String? = null,
        forceReload: Boolean = false,
    ) {
        val currentItem = state.current
        if (currentItem == null) {
            if (player.mediaItemCount > 0) {
                player.clearMediaItems()
            }
            return
        }

        val targetUpcoming = state.userQueue + state.upNext
        val userQueueIds = state.userQueue.mapTo(HashSet()) { it.qid }
        fun originOf(item: QueueItem, isCurrent: Boolean): EngineOrigin =
            if (isCurrent) EngineOrigin.Context
            else originForQueueItem(isUserQueue = item.qid in userQueueIds, isAutoplay = item.sourceType == QueueSourceType.AUTO_SUGGESTED)

        // Case 1: ExoPlayer is empty, forceReload requested (e.g., switching to offline file), or current track does not match state.current
        val exoCurrentId = player.currentMediaItem?.mediaId
        if (forceReload || player.mediaItemCount == 0 || exoCurrentId != currentItem.song.id) {
            // Never nuke a freshly swapped live crossfade deck back to 0:00 during userQueue/upNext reconciliation!
            if (!forceReload && startPositionMs == 0L && PlaybackService.isWithinCrossfadeSwapGrace(exoCurrentId)) {
                syncPlaybackModes(player, state)
                return
            }
            val allItems = (listOf(currentItem) + targetUpcoming).mapIndexed { i, item ->
                item.song.toMediaItem(
                    radio = isRadio && i == 0,
                    playlistStart = if (i == 0) playlistStart else null,
                    fallbackAlbumArt = fallbackAlbumArt,
                    includeArtwork = true,
                ).withEngineOrigin(originOf(item, isCurrent = i == 0))
            }
            val pos = if (startPositionMs > 0L) startPositionMs else 0L
            player.setMediaItems(allItems, 0, pos)
            syncPlaybackModes(player, state)
            player.prepare()
            if (autoPlay) {
                player.play()
            }
            return
        }

        // Case 2: ExoPlayer is already playing currentItem. Diff and sync only upcoming items.
        val curIdx = player.currentMediaItemIndex
        if (curIdx < 0 || curIdx >= player.mediaItemCount) {
            val allItems = (listOf(currentItem) + targetUpcoming).mapIndexed { i, item ->
                item.song.toMediaItem(
                    radio = isRadio && i == 0,
                    playlistStart = if (i == 0) playlistStart else null,
                    fallbackAlbumArt = fallbackAlbumArt,
                    includeArtwork = true,
                ).withEngineOrigin(originOf(item, isCurrent = i == 0))
            }
            val pos = if (startPositionMs > 0L) startPositionMs else 0L
            player.setMediaItems(allItems, 0, pos)
            syncPlaybackModes(player, state)
            player.prepare()
            if (autoPlay) {
                player.play()
            }
            return
        }
        val existingUpcomingCount = (player.mediaItemCount - (curIdx + 1)).coerceAtLeast(0)
        val existingUpcomingItems = if (existingUpcomingCount > 0) {
            (curIdx + 1 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        } else {
            emptyList()
        }
        // Preserve trailing Auto items managed by EngineRadioRefill when QueueManager has no upcoming items past them.
        val nonAutoExistingCount = existingUpcomingItems.indexOfLast { it.engineOrigin() != EngineOrigin.Auto } + 1
        val existingUpcomingIds = existingUpcomingItems.take(
            if (com.velvet.app.engine.PlaybackEngineFlag.isNewEngineActive) {
                maxOf(nonAutoExistingCount, targetUpcoming.size.coerceAtMost(existingUpcomingItems.size))
            } else {
                existingUpcomingItems.size
            },
        ).map { it.mediaId }

        val targetUpcomingIds = targetUpcoming.map { it.song.id }

        // Delta diff: only remove/add after the common prefix instead of wiping all upcoming items
        if (existingUpcomingIds != targetUpcomingIds) {
            val after = (curIdx + 1).coerceAtLeast(0)
            val common = commonPrefixLength(existingUpcomingIds, targetUpcomingIds)
            val removeFrom = after + common
            val removeTo = if (com.velvet.app.engine.PlaybackEngineFlag.isNewEngineActive) {
                (after + nonAutoExistingCount).coerceIn(removeFrom, player.mediaItemCount)
            } else {
                player.mediaItemCount
            }
            if (existingUpcomingIds.size > common && removeFrom < removeTo) {
                player.removeMediaItems(removeFrom, removeTo)
            }
            if (targetUpcoming.size > common) {
                val added = targetUpcoming.drop(common).map { item ->
                    item.song.toMediaItem(
                        fallbackAlbumArt = fallbackAlbumArt,
                        includeArtwork = true,
                    ).withEngineOrigin(originOf(item, isCurrent = false))
                }
                if (removeFrom < player.mediaItemCount) {
                    player.addMediaItems(removeFrom, added)
                } else {
                    player.addMediaItems(added)
                }
            }
        }
        if (targetUpcoming.isNotEmpty()) {
            refreshUpcomingMetadata(player, targetUpcoming.map { it.song }, fallbackAlbumArt)
        }

        syncPlaybackModes(player, state)
    }

    private fun syncPlaybackModes(player: Player, state: QueueState) {
        // Sync repeatMode to ExoPlayer
        val targetExoRepeat = when (state.repeatMode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        if (player.repeatMode != targetExoRepeat) {
            player.repeatMode = targetExoRepeat
        }

        // ShuffleMode is managed deterministically by QueueManager; ExoPlayer's internal shuffle stays off
        if (player.shuffleModeEnabled) {
            player.shuffleModeEnabled = false
        }
    }

    private const val ARTWORK_AHEAD = 2

    internal fun originForQueueItem(isUserQueue: Boolean, isAutoplay: Boolean): EngineOrigin = when {
        isUserQueue -> EngineOrigin.User
        isAutoplay -> EngineOrigin.Auto
        else -> EngineOrigin.Context
    }

    internal fun commonPrefixLength(a: List<String>, b: List<String>): Int {
        val max = minOf(a.size, b.size)
        var i = 0
        while (i < max && a[i] == b[i]) i++
        return i
    }
}
