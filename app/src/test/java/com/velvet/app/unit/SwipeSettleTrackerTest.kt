package com.velvet.app.unit

import com.velvet.app.playback.SwipeSettleTracker
import com.velvet.app.recommendation.engine.RunwayPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeSettleTrackerTest {

    @Test
    fun settlesOnlyWhenTheTargetSongActuallyArrives() {
        val tracker = SwipeSettleTracker(timeoutMs = 2_500L)
        tracker.begin("song_b", nowMs = 0L)
        assertTrue(tracker.isPending)
        assertEquals(SwipeSettleTracker.Outcome.PENDING, tracker.onSongChanged("song_a", 150L))
        assertEquals(SwipeSettleTracker.Outcome.SETTLED, tracker.onSongChanged("song_b", 400L))
        assertFalse(tracker.isPending)
    }

    @Test
    fun aSlowAdvanceTimesOutInsteadOfSnappingEarly() {
        val tracker = SwipeSettleTracker(timeoutMs = 2_500L)
        tracker.begin("song_b", nowMs = 0L)
        assertEquals(SwipeSettleTracker.Outcome.PENDING, tracker.onSongChanged("song_a", 2_000L))
        assertEquals(SwipeSettleTracker.Outcome.TIMED_OUT, tracker.onSongChanged("song_a", 2_600L))
        assertFalse(tracker.isPending)
    }

    @Test
    fun anUnknownTargetSettlesOnTheNextSongChange() {
        val tracker = SwipeSettleTracker()
        tracker.begin(null, nowMs = 0L)
        assertEquals(SwipeSettleTracker.Outcome.SETTLED, tracker.onSongChanged("anything", 300L))
        assertFalse(tracker.isPending)
    }

    @Test
    fun idleTrackerIgnoresSongChanges() {
        val tracker = SwipeSettleTracker()
        assertEquals(SwipeSettleTracker.Outcome.IDLE, tracker.onSongChanged("song_a", 0L))
        assertFalse(tracker.isPending)
    }

    @Test
    fun theCoalesceWindowIsShorterThanTheSettleTimeout() {
        // next() advances after NEXT_COALESCE_WINDOW_MS (150ms); settle timeout must be much larger.
        assertTrue(2_500L > RunwayPolicy.NEXT_COALESCE_WINDOW_MS * 4)
    }
}
