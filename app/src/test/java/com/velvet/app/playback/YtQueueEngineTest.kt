package com.velvet.app.playback

import com.velvet.app.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtQueueEngineTest {
    private fun song(id: String) = Song(
        id = id,
        title = "Title $id",
        artist = "Artist $id",
        durationSec = 200,
    )

    @Test
    fun startBuildsCleanQueueAndHistory() {
        val q = YtQueueEngine.start(listOf(song("1"), song("2"), song("3"), song("4")), startIndex = 1)
        assertEquals("2", q.current?.id)
        assertEquals(listOf("1"), q.history.map { it.id })
        assertEquals(listOf("3", "4"), q.upNext.map { it.id })
        assertEquals("2", q.seedId)
    }

    @Test
    fun appendAutoplayDeduplicatesAndRespectsDismissed() {
        val base = YtQueueEngine.start(listOf(song("1"), song("2"), song("3")), startIndex = 1)
        val next = YtQueueEngine.appendAutoplay(
            snapshot = base,
            candidates = listOf(song("1"), song("2"), song("3"), song("4"), song("4"), song("5"), song("6")),
            dismissedIds = setOf("5"),
        )
        assertEquals(listOf("3", "4", "6"), next.upNext.map { it.id })
    }

    @Test
    fun advancePrioritizesUserQueueBeforeUpNext() {
        var q = YtQueueEngine.start(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        q = YtQueueEngine.enqueueUser(q, song("u1"))
        q = YtQueueEngine.playNextUser(q, song("u0"))
        q = YtQueueEngine.advance(q)
        assertEquals("u0", q.current?.id)
        q = YtQueueEngine.advance(q)
        assertEquals("u1", q.current?.id)
        q = YtQueueEngine.advance(q)
        assertEquals("2", q.current?.id)
    }

    @Test
    fun previousRestartsAboveThresholdAndStepsBackBelow() {
        val q = YtQueueEngine.start(listOf(song("1"), song("2"), song("3")), startIndex = 1)
        val (same, restarted) = YtQueueEngine.previous(q, positionMs = 5_000L)
        assertTrue(restarted)
        assertEquals("2", same.current?.id)

        val (back, restarted2) = YtQueueEngine.previous(q, positionMs = 1_000L)
        assertFalse(restarted2)
        assertEquals("1", back.current?.id)
        assertEquals(listOf("2", "3"), back.upNext.map { it.id })
    }

    @Test
    fun shouldRotateSeedTriggersWhenFreshCountLowAndTailDiffers() {
        assertTrue(YtQueueEngine.shouldRotateSeed(freshCount = 2, tailSeedId = "tail", currentSeedId = "head"))
        assertFalse(YtQueueEngine.shouldRotateSeed(freshCount = 8, tailSeedId = "tail", currentSeedId = "head"))
        assertFalse(YtQueueEngine.shouldRotateSeed(freshCount = 1, tailSeedId = "head", currentSeedId = "head"))
        assertFalse(YtQueueEngine.shouldRotateSeed(freshCount = 0, tailSeedId = null, currentSeedId = "head"))
    }
}
