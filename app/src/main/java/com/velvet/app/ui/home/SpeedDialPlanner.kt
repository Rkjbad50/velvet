package com.velvet.app.ui.home

import com.velvet.app.data.Song
import com.velvet.app.playback.SongIdentity
import kotlin.random.Random

/**
 * Pure, deterministic planner for VELVET's 2-page (18-tile) smart Speed Dial.
 *
 * Rules:
 * - Keeps between 0 and [MAX_HISTORY_SEEDS] (3) recently played tracks inside the grid.
 * - Fills the remaining 15-18 tiles with recommendations derived from those seed tracks
 *   (falling back to curated/chart songs when fewer recommendations are available).
 * - Never pins history tracks to fixed top-left slots: their positions are scattered
 *   deterministically per [epoch] (which advances every [REFRESH_EVERY_PLAYS] songs played),
 *   so the layout feels alive without flickering between recompositions.
 */
internal object SpeedDialPlanner {
    const val MAX_HISTORY_SEEDS = 3
    const val REFRESH_EVERY_PLAYS = 3
    const val TARGET_SIZE = 18

    /** Advances once every [REFRESH_EVERY_PLAYS] unique song plays. */
    fun epochFor(playCount: Int): Int = (playCount.coerceAtLeast(0)) / REFRESH_EVERY_PLAYS

    /** Interleaves recommendation lists round-robin so every seed track contributes fairly. */
    fun interleave(lists: List<List<Song>>, excludeKeys: Set<String> = emptySet()): List<Song> {
        if (lists.isEmpty()) return emptyList()
        val seen = HashSet<String>(excludeKeys)
        val out = ArrayList<Song>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in lists) {
                val song = list.getOrNull(i) ?: continue
                val key = SongIdentity.canonicalKeyOf(song)
                if (seen.add(key)) out += song
            }
        }
        return out
    }

    /**
     * Composes up to [targetSize] unique songs containing at most [maxHistory] recent tracks
     * mixed into non-fixed positions determined by [epoch].
     */
    fun compose(
        recentSeeds: List<Song>,
        recommendations: List<Song>,
        fallback: List<Song>,
        epoch: Int,
        maxHistory: Int = MAX_HISTORY_SEEDS,
        targetSize: Int = TARGET_SIZE,
    ): List<Song> {
        val seedLimit = maxHistory.coerceIn(0, MAX_HISTORY_SEEDS)
        val seen = HashSet<String>()

        val keptHistory = ArrayList<Song>(seedLimit)
        for (song in recentSeeds) {
            if (keptHistory.size >= seedLimit) break
            val key = SongIdentity.canonicalKeyOf(song)
            if (seen.add(key)) keptHistory += song
        }

        val recNeeded = (targetSize - keptHistory.size).coerceAtLeast(0)
        val recPool = ArrayList<Song>(recNeeded)

        for (song in recommendations) {
            if (recPool.size >= recNeeded) break
            val key = SongIdentity.canonicalKeyOf(song)
            if (seen.add(key)) recPool += song
        }
        for (song in fallback) {
            if (recPool.size >= recNeeded) break
            val key = SongIdentity.canonicalKeyOf(song)
            if (seen.add(key)) recPool += song
        }

        val total = keptHistory.size + recPool.size
        if (total == 0) return emptyList()

        // Scatter history tracks across non-fixed positions seeded by epoch.
        val rng = Random(seed = epoch * 7919L + total * 31L)
        val result = arrayOfNulls<Song>(total)
        val allSlots = (0 until total).shuffled(rng)
        val historySlots = allSlots.take(keptHistory.size).toHashSet()

        var hIdx = 0
        var rIdx = 0
        for (slot in 0 until total) {
            result[slot] = if (slot in historySlots && hIdx < keptHistory.size) {
                keptHistory[hIdx++]
            } else {
                recPool[rIdx++]
            }
        }
        return result.filterNotNull()
    }
}
