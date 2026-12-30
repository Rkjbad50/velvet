package com.velvet.app.ui.home

import com.velvet.app.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedDialPlannerTest {

    private fun song(id: String, title: String = "Song $id", artist: String = "Artist $id") =
        Song(id = id, title = title, artist = artist)

    @Test
    fun capsHistoryAtThreeAndFillsRestWithRecommendations() {
        val recent = (1..8).map { song("r$it") }
        val recs = (1..20).map { song("rec$it") }
        val fallback = (1..20).map { song("fb$it") }

        val dial = SpeedDialPlanner.compose(recent, recs, fallback, epoch = 1)
        assertEquals(18, dial.size)
        val historyCount = dial.count { it.id.startsWith("r") && !it.id.startsWith("rec") }
        assertEquals(3, historyCount)
        assertEquals(15, dial.count { it.id.startsWith("rec") })
        assertEquals(18, dial.map { it.id }.toSet().size)
    }

    @Test
    fun allowsZeroHistoryOnColdStart() {
        val recs = (1..18).map { song("rec$it") }
        val dial = SpeedDialPlanner.compose(emptyList(), recs, emptyList(), epoch = 0)
        assertEquals(18, dial.size)
        assertTrue(dial.all { it.id.startsWith("rec") })
    }

    @Test
    fun epochAdvancesEveryThreeSongsPlayed() {
        assertEquals(0, SpeedDialPlanner.epochFor(0))
        assertEquals(0, SpeedDialPlanner.epochFor(1))
        assertEquals(0, SpeedDialPlanner.epochFor(2))
        assertEquals(1, SpeedDialPlanner.epochFor(3))
        assertEquals(1, SpeedDialPlanner.epochFor(5))
        assertEquals(2, SpeedDialPlanner.epochFor(6))
    }

    @Test
    fun historyPositionsVaryAcrossEpochsAndAreNotAlwaysFixedAtStart() {
        val recent = (1..3).map { song("seed$it") }
        val recs = (1..18).map { song("rec$it") }

        val positionsByEpoch = (0..5).map { epoch ->
            val dial = SpeedDialPlanner.compose(recent, recs, emptyList(), epoch = epoch)
            dial.mapIndexedNotNull { idx, s -> if (s.id.startsWith("seed")) idx else null }
        }

        // At least two distinct epochs should place seeds in different slots
        assertTrue(positionsByEpoch.toSet().size >= 3)
        // Not every epoch pins history at [0, 1, 2]
        assertTrue(positionsByEpoch.any { it != listOf(0, 1, 2) })
        // Same epoch is deterministic (zero UI flicker)
        val a = SpeedDialPlanner.compose(recent, recs, emptyList(), epoch = 4)
        val b = SpeedDialPlanner.compose(recent, recs, emptyList(), epoch = 4)
        assertEquals(a.map { it.id }, b.map { it.id })
        assertNotEquals(
            SpeedDialPlanner.compose(recent, recs, emptyList(), epoch = 1).map { it.id },
            SpeedDialPlanner.compose(recent, recs, emptyList(), epoch = 2).map { it.id },
        )
    }

    @Test
    fun interleaveDistributesAcrossSeedsFairly() {
        val interleaved = SpeedDialPlanner.interleave(
            lists = listOf(
                listOf(song("a1"), song("a2")),
                listOf(song("b1"), song("b2")),
                listOf(song("c1"), song("c2")),
            ),
            excludeKeys = emptySet(),
        )
        assertEquals(listOf("a1", "b1", "c1", "a2", "b2", "c2"), interleaved.map { it.id })
    }
}
