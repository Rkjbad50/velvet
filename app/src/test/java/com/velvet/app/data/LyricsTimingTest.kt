package com.velvet.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTimingTest {

    private val sample = listOf(
        Lyrics.Line(timeMs = 1_000L, text = "First line"),
        Lyrics.Line(timeMs = 4_000L, text = "Second line"),
        Lyrics.Line(timeMs = 8_500L, text = "Third line"),
    )

    @Test
    fun lineAtUsesBinarySearchWithAeriLeadMs() {
        assertEquals(-1, LyricsTiming.lineAt(sample, 0L))
        assertEquals(-1, LyricsTiming.lineAt(sample, 949L))
        // At 950ms + 50ms LEAD_MS == 1000ms -> switches to first line.
        assertEquals(0, LyricsTiming.lineAt(sample, 950L))
        assertEquals(0, LyricsTiming.lineAt(sample, 3_900L))
        assertEquals(1, LyricsTiming.lineAt(sample, 3_950L))
        assertEquals(2, LyricsTiming.lineAt(sample, 12_000L))
    }

    @Test
    fun steadyPlaceAbsorbsSmallBackwardJitterOnly() {
        val steady = SteadyPlace()
        assertEquals(5_000L, steady.at(5_000L, "songA"))
        // 300ms backward correction (< 1000ms) is absorbed
        assertEquals(5_000L, steady.at(4_700L, "songA"))
        // Large backward seek (>= 1000ms) snaps immediately
        assertEquals(2_000L, steady.at(2_000L, "songA"))
        // New song resets immediately even for small backward delta
        assertEquals(1_500L, steady.at(1_500L, "songB"))
    }
}
