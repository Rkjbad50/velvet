package com.velvet.app.engine

import com.velvet.app.playback.QueueExoAdapter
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
}
