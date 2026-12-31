/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * Autoplay refill rules and single-flight controller adapted from Aeri Mobile's RadioRefill.kt.
 */
package com.velvet.app.engine

import android.net.Uri
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.velvet.app.VelvetApp
import com.velvet.app.data.JioSaavnSource
import com.velvet.app.data.Song
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.isPureMusic
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.search.VelvetBrowse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pure autoplay rules matching Aeri Mobile's `RadioRules`.
 */
internal object EngineRadioRules {
    /** Refill when this many songs or fewer remain in play order. */
    const val LOW = 3

    /** Minimum tracks requested from `RDAMVM<seedId>`. */
    const val MIN_REQUEST_COUNT = 25

    /**
     * Whether autoplay should request more songs:
     * - Normal refill: autoplay ON, repeat OFF, last item is `Auto`, and `remaining <= 3`.
     * - Single song or finished list: autoplay ON, repeat OFF, `!lastIsAuto`, and `remaining == 0`
     *   (starts radio once from the last song).
     */
    fun wantsRefill(
        autoplay: Boolean,
        repeatOff: Boolean,
        lastIsAuto: Boolean,
        remaining: Int,
        hasSeed: Boolean,
    ): Boolean {
        if (!autoplay || !repeatOff || !hasSeed) return false
        return if (lastIsAuto) remaining <= LOW else remaining == 0
    }

    /**
     * Filters [radio] candidates preserving YouTube Music's order:
     * - Drops duplicates by `id` (both against [knownIds] and within [radio])
     * - Drops duplicates by [sameSongKey] (against [knownSongKeys] and within [radio])
     * - Drops anything rejected by [isBarred] (dismissed/hidden/non-audio)
     */
    fun fresh(
        radio: List<Song>,
        knownIds: Set<String>,
        knownSongKeys: Set<String> = emptySet(),
        sameSongKey: (Song) -> String = ::defaultSongKey,
        isBarred: (Song) -> Boolean = { false },
    ): List<Song> {
        val seenIds = HashSet(knownIds)
        val seenKeys = HashSet(knownSongKeys)
        val out = ArrayList<Song>()
        for (song in radio) {
            if (isBarred(song)) continue
            if (!seenIds.add(song.id)) continue
            val key = sameSongKey(song)
            if (key.isNotBlank() && !seenKeys.add(key)) continue
            out += song
        }
        return out
    }

    /** Normalized `title|primaryArtist` identity key for duplicate filtering. */
    fun defaultSongKey(song: Song): String {
        val title = song.title.lowercase()
            .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), "")
            .replace(Regex("""[^a-z0-9]"""), "")
        val artist = song.artist.lowercase()
            .split(Regex("""[,&/]|\bfeat\.?|\bft\.?"""))
            .firstOrNull()
            .orEmpty()
            .replace(Regex("""[^a-z0-9]"""), "")
        return if (title.isBlank()) "" else "$title|$artist"
    }
}

/**
 * Single-path autoplay controller for [EnginePlaybackService].
 * NEVER calls `AutoplayRefillCoordinator`, `RunwayController`, or `PlayerConnection` fallbacks.
 */
@OptIn(UnstableApi::class)
internal class EngineRadioRefill(
    @Volatile private var player: ExoPlayer,
    private val scope: CoroutineScope,
    private val mainHandler: Handler,
    private val onAppended: () -> Unit,
) {
    fun updatePlayer(next: ExoPlayer) {
        player = next
    }
    private val heardIds = HashSet<String>()
    private var job: Job? = null
    private var askedSeed: String? = null
    private var queueGeneration: Long = 0L

    fun onSongStarted(songId: String) {
        if (songId.isNotBlank()) heardIds += songId
    }

    fun onQueueReplaced() {
        queueGeneration++
        job?.cancel()
        job = null
        askedSeed = null
    }

    fun check(force: Boolean = false) {
        if (job?.isActive == true) return
        if (!force && !player.isPlaying) return
        val count = player.mediaItemCount
        if (count == 0) return

        val autoplay = runCatching { VelvetApp.library.data.value.autoplay }.getOrDefault(true)
        if (!autoplay) return
        val repeatOff = player.repeatMode == Player.REPEAT_MODE_OFF
        val lastItem = player.getMediaItemAt(count - 1)
        val lastIsAuto = lastItem.engineOrigin() == EngineOrigin.Auto
        val remaining = countRemaining()

        if (!force && !EngineRadioRules.wantsRefill(autoplay, repeatOff, lastIsAuto, remaining, lastItem.mediaId.isNotBlank())) {
            return
        }

        val seedId = lastItem.mediaId
        if (seedId.isBlank()) return
        if (force) {
            askedSeed = null
        } else if (seedId == askedSeed) {
            return
        }
        askedSeed = seedId
        val gen = queueGeneration
        val seedTitle = lastItem.mediaMetadata.title?.toString().orEmpty()
        val seedArtist = lastItem.mediaMetadata.artist?.toString().orEmpty()

        job = scope.launch {
            val ytSeedId = if (JioSaavnSource.isJioSaavnId(seedId)) {
                runCatching {
                    val query = "$seedTitle $seedArtist".trim()
                    YouTubeMusicInnertube.searchSongs(query).firstOrNull()?.id
                }.getOrNull()
            } else {
                seedId
            }

            if (ytSeedId.isNullOrBlank()) {
                DiagnosticsLogger.w("EngineAutoplay", "Could not resolve YT seed for $seedId")
                mainHandler.post { if (askedSeed == seedId) askedSeed = null }
                return@launch
            }

            val radio = try {
                VelvetBrowse.radio(videoId = ytSeedId, limit = EngineRadioRules.MIN_REQUEST_COUNT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagnosticsLogger.w("EngineAutoplay", "Radio refill failed for $ytSeedId: ${e.javaClass.simpleName}")
                mainHandler.post { if (askedSeed == seedId) askedSeed = null }
                return@launch
            }

            mainHandler.post {
                val curCount = player.mediaItemCount
                if (gen != queueGeneration || curCount == 0) return@post
                if (player.getMediaItemAt(curCount - 1).mediaId != seedId) return@post

                val knownIds = HashSet<String>(heardIds)
                val knownKeys = HashSet<String>()
                for (i in 0 until curCount) {
                    val mi = player.getMediaItemAt(i)
                    knownIds += mi.mediaId
                    val md = mi.mediaMetadata
                    knownKeys += EngineRadioRules.defaultSongKey(
                        Song(mi.mediaId, md.title?.toString().orEmpty(), md.artist?.toString().orEmpty(), 0L),
                    )
                }

                val accepted = EngineRadioRules.fresh(
                    radio = radio,
                    knownIds = knownIds,
                    knownSongKeys = knownKeys,
                    isBarred = { song ->
                        com.velvet.app.playback.DismissedTrackRegistry.isDismissed(song) || !song.isPureMusic()
                    },
                )

                if (accepted.isNotEmpty()) {
                    val newItems = accepted.map { it.toAutoMediaItem() }
                    player.addMediaItems(newItems)
                    DiagnosticsLogger.i(
                        "EngineAutoplay",
                        "Refilled seed=$seedId added=${newItems.size}/${radio.size} total=${player.mediaItemCount}",
                    )
                    onAppended()
                } else {
                    DiagnosticsLogger.i("EngineAutoplay", "Refill yielded 0 new songs for seed=$seedId (raw=${radio.size})")
                }
            }
        }
    }

    private fun countRemaining(): Int {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return 0
        var idx = player.currentMediaItemIndex
        var count = 0
        while (count <= EngineRadioRules.LOW) {
            idx = timeline.getNextWindowIndex(idx, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            if (idx == C.INDEX_UNSET) break
            count++
        }
        return count
    }

    private fun Song.toAutoMediaItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri("velvet://track/$id")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setArtworkUri(thumb?.let(Uri::parse))
                    .build(),
            )
            .build()
            .withEngineOrigin(EngineOrigin.Auto)
}
