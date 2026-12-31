package com.velvet.app.engine

import com.velvet.app.data.Song
import com.velvet.app.playback.PlayerQueueManager
import com.velvet.app.playback.QueueExoAdapter
import com.velvet.app.playback.QueueItem
import com.velvet.app.playback.QueueSourceType
import com.velvet.app.playback.QueueState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSingleAutoplayTest {

    @Test
    fun originForQueueItemMapsUserAutoAndContextCorrectly() {
        assertEquals(EngineOrigin.User, QueueExoAdapter.originForQueueItem(isUserQueue = true, isAutoplay = false))
        assertEquals(EngineOrigin.User, QueueExoAdapter.originForQueueItem(isUserQueue = true, isAutoplay = true))
        assertEquals(EngineOrigin.Auto, QueueExoAdapter.originForQueueItem(isUserQueue = false, isAutoplay = true))
        assertEquals(EngineOrigin.Context, QueueExoAdapter.originForQueueItem(isUserQueue = false, isAutoplay = false))
    }

    @Test
    fun radioRefillRespectsAutoplayOffAndRepeatModes() {
        assertFalse(EngineRadioRules.wantsRefill(autoplay = false, repeatOff = true, lastIsAuto = false, remaining = 0, hasSeed = true))
        assertFalse(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = false, lastIsAuto = false, remaining = 0, hasSeed = true))
        assertFalse(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = false, remaining = 0, hasSeed = false))
        assertFalse(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = false, remaining = 1, hasSeed = true))
        assertTrue(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = false, remaining = 0, hasSeed = true))
        assertTrue(EngineRadioRules.wantsRefill(autoplay = true, repeatOff = true, lastIsAuto = true, remaining = 2, hasSeed = true))
    }

    @Test
    fun mirrorUpcomingFromEnginePreservesOriginsAndDeduplicates() {
        val current = Song("cur1", "Current Song", "Artist A", 180L)
        val userSong = Song("usr1", "User Next", "Artist B", 200L)
        val autoSong1 = Song("aut1", "Auto One", "Artist C", 210L)
        val autoSong2 = Song("aut2", "Auto Two", "Artist D", 190L)
        val ctxSong = Song("ctx1", "Context Track", "Artist E", 220L)

        val initial = QueueState(
            current = QueueItem(current, sourceType = QueueSourceType.CONTEXT),
            sourceList = listOf(QueueItem(current, sourceType = QueueSourceType.CONTEXT)),
            upNext = emptyList(),
            userQueue = emptyList(),
        )

        val (mirrored, changed) = PlayerQueueManager.mirrorUpcomingFromEngine(
            state = initial,
            items = listOf(
                current to QueueSourceType.CONTEXT, // duplicate of current -> skipped
                userSong to QueueSourceType.USER_MANUAL,
                autoSong1 to QueueSourceType.AUTO_SUGGESTED,
                autoSong1 to QueueSourceType.AUTO_SUGGESTED, // duplicate -> skipped
                ctxSong to QueueSourceType.CONTEXT,
                autoSong2 to QueueSourceType.AUTO_SUGGESTED,
            ),
        )

        assertTrue(changed)
        assertEquals(listOf("usr1"), mirrored.userQueue.map { it.song.id })
        assertEquals(listOf("aut1", "ctx1", "aut2"), mirrored.upNext.map { it.song.id })
        assertEquals(QueueSourceType.USER_MANUAL, mirrored.userQueue[0].sourceType)
        assertEquals(QueueSourceType.AUTO_SUGGESTED, mirrored.upNext[0].sourceType)
        assertEquals(QueueSourceType.CONTEXT, mirrored.upNext[1].sourceType)
        assertEquals(QueueSourceType.AUTO_SUGGESTED, mirrored.upNext[2].sourceType)

        // When Autoplay is turned OFF and ExoPlayer timeline is empty, stale upcoming items clear 1-to-1.
        val (cleared, clearedChanged) = PlayerQueueManager.mirrorUpcomingFromEngine(
            state = mirrored,
            items = emptyList(),
        )
        assertTrue(clearedChanged)
        assertTrue(cleared.userQueue.isEmpty())
        assertTrue(cleared.upNext.isEmpty())
    }
}
