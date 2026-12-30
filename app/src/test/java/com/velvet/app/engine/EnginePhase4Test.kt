package com.velvet.app.engine

import com.velvet.app.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnginePhase4Test {

    @Test
    fun `wantsRefill enforces autoplay, repeat off, lastIsAuto, and remaining threshold`() {
        // Normal refill when last item is Auto and <= 3 remain
        assertTrue(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = true, remaining = 3, hasSeed = true))
        assertTrue(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = true, remaining = 0, hasSeed = true))
        assertFalse(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = true, remaining = 4, hasSeed = true))

        // Autoplay off or repeat on -> never refill
        assertFalse(EngineRadioRules.wantsRefill(autoplay = false, repeatOff = true, lastIsAuto = true, remaining = 0, hasSeed = true))
        assertFalse(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = false, lastIsAuto = true, remaining = 0, hasSeed = true))

        // Single song / finished list -> starts radio once when remaining == 0
        assertTrue(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = false, remaining = 0, hasSeed = true))
        assertFalse(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = false, remaining = 1, hasSeed = true))
    }

    @Test
    fun `fresh drops duplicates by id, same song key, and barred items`() {
        val knownIds = setOf("id1")
        val knownKeys = setOf(EngineRadioRules.defaultSongKey(Song("x", "Kesariya", "Arijit Singh", 250L)))
        val radio = listOf(
            Song("id1", "Already Queued", "Artist A", 200L),
            Song("id2", "Kesariya (Official Video)", "Arijit Singh, Pritam", 252L),
            Song("id3", "Banned Song", "Bad Artist", 190L),
            Song("id4", "Fresh Track", "Artist B", 210L),
            Song("id4", "Fresh Track Duplicate", "Artist B", 210L),
        )
        val out = EngineRadioRules.fresh(
            radio = radio,
            knownIds = knownIds,
            knownSongKeys = knownKeys,
            isBarred = { it.id == "id3" },
        )
        assertEquals(listOf("id4"), out.map { it.id })
    }

    @Test
    fun `simulates 30 unique songs in a row from one seed with zero duplicates`() {
        val seenIds = mutableSetOf("seed0")
        val seenKeys = mutableSetOf(EngineRadioRules.defaultSongKey(Song("seed0", "Song 0", "Artist 0", 200L)))
        val played = mutableListOf("seed0")

        var batch = 1
        while (played.size < 31) {
            val candidates = (0 until 15).map { idx ->
                val n = batch * 10 + idx
                Song("id_$n", "Song $n", "Artist ${n % 7}", 200L)
            }
            val added = EngineRadioRules.fresh(candidates, seenIds, seenKeys)
            assertTrue(added.isNotEmpty())
            for (s in added) {
                seenIds += s.id
                seenKeys += EngineRadioRules.defaultSongKey(s)
                played += s.id
            }
            batch++
        }
        assertEquals(played.size, played.distinct().size)
        assertTrue(played.size >= 31)
    }
}
