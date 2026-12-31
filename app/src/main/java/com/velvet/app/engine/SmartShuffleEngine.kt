package com.velvet.app.engine

import com.velvet.app.data.Song
import kotlin.random.Random

/**
 * Pure-Kotlin Spotify-inspired Smart Shuffle engine (zero Android dependencies).
 *
 * Key design choices based on Martin Fiedler's dithered shuffle and optimal interleaving:
 * 1. **Perceptual artist spacing:** Songs are grouped by primary artist and placed at evenly
 *    spaced normalized slots with bounded random jitter so the same artist never clumps.
 * 2. **Strict weaving ratio:** Injects 1 Smart track after every [ratio] playlist tracks
 *    (default 3:1) without ever dropping or replacing original playlist tracks.
 * 3. **Freshness & cooldown:** Rotates seeds across calls and drops early-skipped artists so
 *    repeated Smart Shuffle sessions stay fresh instead of repeating a cached loop.
 */
object SmartShuffleEngine {

    /** A single tagged entry emitted by [weaveRecommendations]. */
    data class WovenTrack(
        val song: Song,
        val isSmart: Boolean,
    )

    /** Normalizes a song's primary artist name for grouping, spacing, and cooldowns. */
    fun primaryArtistKey(artist: String): String =
        artist.lowercase()
            .substringBefore(" • ")
            .replace(" - topic", "")
            .split(Regex("""[,&;/]|\bfeat\.?|\bft\.?"""))
            .firstOrNull()
            .orEmpty()
            .replace(Regex("""[^a-z0-9]"""), "")

    /**
     * Dithered artist-spaced shuffle:
     * - Places [currentId] (if found) at index `0`.
     * - Groups remaining songs by primary artist, shuffles within each group, and assigns each
     *   track an evenly spaced position across `[0, 1]` with bounded jitter (`±0.4 / groupSize`).
     * - Performs a light adjacent-swap pass to eliminate any remaining back-to-back artist pair
     *   whenever a valid alternative exists.
     */
    fun ditheredArtistShuffle(
        songs: List<Song>,
        currentId: String? = null,
        rng: Random = Random.Default,
    ): List<Song> {
        if (songs.size <= 1) return songs.toList()

        val pinned = if (currentId != null) songs.firstOrNull { it.id == currentId } else null
        val rest = if (pinned != null) songs.filterNot { it.id == pinned.id } else songs

        val byArtist = rest.groupBy { primaryArtistKey(it.artist).ifBlank { it.id } }
        val slotted = ArrayList<Pair<Double, Song>>(rest.size)

        for ((_, group) in byArtist) {
            val shuffled = group.shuffled(rng)
            val n = shuffled.size
            val baseOffset = rng.nextDouble() / n.toDouble()
            for (i in shuffled.indices) {
                val ideal = (i.toDouble() / n.toDouble()) + baseOffset
                val jitter = (rng.nextDouble() - 0.5) * (0.8 / n.toDouble())
                slotted += ((ideal + jitter).coerceIn(0.0, 1.0) to shuffled[i])
            }
        }

        val ordered = slotted.sortedBy { it.first }.map { it.second }.toMutableList()
        val result = if (pinned != null) {
            mutableListOf(pinned).apply { addAll(ordered) }
        } else {
            ordered
        }

        // One clean pass to break any accidental adjacent same-artist pair.
        val startAt = if (pinned != null) 1 else 0
        for (i in (startAt + 1) until result.size) {
            val prevArtist = primaryArtistKey(result[i - 1].artist)
            val curArtist = primaryArtistKey(result[i].artist)
            if (prevArtist.isNotBlank() && prevArtist == curArtist) {
                val nextArtist = result.getOrNull(i + 1)?.let { primaryArtistKey(it.artist) }
                val swapIdx = (i + 1 until result.size).firstOrNull { j ->
                    val candArtist = primaryArtistKey(result[j].artist)
                    candArtist != prevArtist && (nextArtist == null || candArtist != nextArtist)
                }
                if (swapIdx != null) {
                    val tmp = result[i]
                    result[i] = result[swapIdx]
                    result[swapIdx] = tmp
                }
            }
        }
        return result
    }

    /**
     * Picks up to [maxSeeds] diverse playlist tracks, prioritizing tracks not in [recentlyUsedSeedIds]
     * and belonging to distinct primary artists.
     */
    fun pickFreshSeeds(
        playlistTracks: List<Song>,
        currentSong: Song?,
        recentlyUsedSeedIds: Set<String> = emptySet(),
        maxSeeds: Int = 3,
        rng: Random = Random.Default,
    ): List<Song> {
        if (playlistTracks.isEmpty() || maxSeeds <= 0) return emptyList()
        val picked = ArrayList<Song>(maxSeeds)
        val seenIds = HashSet<String>()
        val seenArtists = HashSet<String>()

        fun tryAdd(song: Song): Boolean {
            if (song.id.isBlank() || song.id in seenIds) return false
            val artistKey = primaryArtistKey(song.artist)
            if (artistKey.isNotBlank() && artistKey in seenArtists) return false
            picked += song
            seenIds += song.id
            if (artistKey.isNotBlank()) seenArtists += artistKey
            return picked.size >= maxSeeds
        }

        if (currentSong != null && currentSong.id !in recentlyUsedSeedIds) {
            if (tryAdd(currentSong)) return picked
        }

        val fresh = playlistTracks.filter { it.id !in recentlyUsedSeedIds }.shuffled(rng)
        for (s in fresh) {
            if (tryAdd(s)) return picked
        }

        // Fall back to previously used seeds only when the playlist has no unused ones left.
        for (s in playlistTracks.shuffled(rng)) {
            if (tryAdd(s)) return picked
        }
        return picked
    }

    /**
     * Strictly weaves 1 Smart recommendation after every [ratio] playlist tracks.
     * - Never drops or reorders [playlistTracks].
     * - Deduplicates candidates by `id` and [EngineRadioRules.defaultSongKey].
     * - Respects [excludedIds] (e.g. dismissed/heard tracks) and [cooldownArtists].
     * - Avoids placing a Smart track with the same primary artist as the preceding playlist track.
     */
    fun weaveRecommendations(
        playlistTracks: List<Song>,
        candidates: List<Song>,
        ratio: Int = 3,
        maxInject: Int = 12,
        excludedIds: Set<String> = emptySet(),
        cooldownArtists: Set<String> = emptySet(),
    ): List<WovenTrack> {
        if (playlistTracks.isEmpty()) return emptyList()
        val safeRatio = ratio.coerceAtLeast(1)
        if (candidates.isEmpty() || maxInject <= 0) {
            return playlistTracks.map { WovenTrack(it, isSmart = false) }
        }

        val seenIds = HashSet<String>(excludedIds)
        val seenKeys = HashSet<String>()
        for (s in playlistTracks) {
            seenIds += s.id
            val key = EngineRadioRules.defaultSongKey(s)
            if (key.isNotBlank()) seenKeys += key
        }

        val pool = ArrayList<Song>()
        for (c in candidates) {
            if (c.id.isBlank()) continue
            val artistKey = primaryArtistKey(c.artist)
            if (artistKey.isNotBlank() && artistKey in cooldownArtists) continue
            if (!seenIds.add(c.id)) continue
            val key = EngineRadioRules.defaultSongKey(c)
            if (key.isNotBlank() && !seenKeys.add(key)) continue
            pool += c
        }

        val out = ArrayList<WovenTrack>(playlistTracks.size + minOf(pool.size, maxInject))
        var injected = 0
        for (i in playlistTracks.indices) {
            val track = playlistTracks[i]
            out += WovenTrack(track, isSmart = false)
            val atWeaveSlot = (i + 1) % safeRatio == 0
            if (atWeaveSlot && injected < maxInject && pool.isNotEmpty()) {
                val prevArtist = primaryArtistKey(track.artist)
                val nextArtist = playlistTracks.getOrNull(i + 1)?.let { primaryArtistKey(it.artist) }
                val pickIdx = pool.indexOfFirst { cand ->
                    val a = primaryArtistKey(cand.artist)
                    a.isBlank() || (a != prevArtist && (nextArtist == null || a != nextArtist))
                }.takeIf { it >= 0 } ?: 0
                val picked = pool.removeAt(pickIdx)
                out += WovenTrack(picked, isSmart = true)
                injected++
            }
        }
        return out
    }

    /** Removes all Smart-injected entries while preserving the exact order of original tracks. */
    fun stripSmart(tracks: List<WovenTrack>): List<WovenTrack> =
        tracks.filterNot { it.isSmart }
}
