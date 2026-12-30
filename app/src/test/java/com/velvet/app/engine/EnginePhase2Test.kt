package com.velvet.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnginePhase2Test {

    @Test
    fun `refusal tracker refreshes once then blocks for 10 minutes`() {
        var now = 1_000L
        val tracker = EngineRefusalTracker(clockMs = { now })

        // First refusal -> refresh same source (not blocked yet)
        assertTrue(tracker.onRefusal("song1", "VISIONOS"))
        assertFalse(tracker.isBlocked("song1", "VISIONOS"))

        // Second refusal -> block for 10 minutes
        assertFalse(tracker.onRefusal("song1", "VISIONOS"))
        assertTrue(tracker.isBlocked("song1", "VISIONOS"))
        assertFalse(tracker.isBlocked("song1", "IOS_PRODUCER"))

        // Still blocked before 10 min
        now += EngineRefusalTracker.REFUSAL_TTL_MS - 1L
        assertTrue(tracker.isBlocked("song1", "VISIONOS"))

        // Expired after 10 min
        now += 1L
        assertFalse(tracker.isBlocked("song1", "VISIONOS"))
    }

    @Test
    fun `failed songs honors retry limit, otherStream bypass, and 3-skip pause`() {
        val fs = EngineFailedSongs()
        // Switching source does not consume retries
        assertTrue(fs.again("s1", otherStream = true))
        assertTrue(fs.again("s1", otherStream = false)) // 1
        assertTrue(fs.again("s1", otherStream = false)) // 2
        assertFalse(fs.again("s1", otherStream = false)) // 3 -> exhausted

        assertTrue(fs.skip(hasNext = true))  // skip 1
        fs.songChanged()                     // still skipping, count kept
        assertTrue(fs.skip(hasNext = true))  // skip 2
        assertFalse(fs.skip(hasNext = true)) // skip 3 -> pause!
    }

    @Test
    fun `network wait resumes only when playback was active`() {
        val nw = EngineNetworkWait()
        nw.failed(wasPlaying = false)
        assertFalse(nw.onNetworkBack(playRequested = false))

        nw.failed(wasPlaying = true)
        assertTrue(nw.onNetworkBack(playRequested = false))
        // Cleared after returning
        assertFalse(nw.onNetworkBack(playRequested = false))

        nw.failed(wasPlaying = true)
        nw.over()
        assertFalse(nw.onNetworkBack(playRequested = false))
    }

    @Test
    fun `youtube client order puts IOS_PRODUCER before VISIONOS after Phase 2 measurements`() {
        assertEquals(listOf("IOS_PRODUCER", "VISIONOS"), EngineYouTubeClient.CLIENT_ORDER.map { it.name })
        assertEquals(listOf(251, 140, 139), EngineYouTubeClient.itagsFor(dataSaver = false))
        assertEquals(listOf(250, 249, 139, 251, 140), EngineYouTubeClient.itagsFor(dataSaver = true))
    }
}
