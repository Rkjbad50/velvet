package com.velvet.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeCurveTest {

    @Test
    fun endpointsStartAtOutgoingOneAndEndAtIncomingOne() {
        CrossfadeStyle.entries.forEach { style ->
            val start = CrossfadeCurve.gains(0f, style)
            val end = CrossfadeCurve.gains(1f, style)
            assertEquals(1f, start.outgoing, 0.001f)
            assertEquals(0f, start.incoming, 0.001f)
            assertEquals(0f, end.outgoing, 0.001f)
            assertEquals(1f, end.incoming, 0.001f)
        }
    }

    @Test
    fun smoothCurveMaintainsEqualPowerAtMidpoint() {
        val mid = CrossfadeCurve.gains(0.5f, CrossfadeStyle.SMOOTH)
        val power = mid.outgoing * mid.outgoing + mid.incoming * mid.incoming
        assertEquals(1f, power, 0.005f)
    }

    @Test
    fun linearCurveSplitsEvenlyAtMidpoint() {
        val mid = CrossfadeCurve.gains(0.5f, CrossfadeStyle.LINEAR)
        assertEquals(0.5f, mid.outgoing, 0.001f)
        assertEquals(0.5f, mid.incoming, 0.001f)
    }

    @Test
    fun bassSwapAndFromIdFallbackWorkCleanly() {
        val early = CrossfadeCurve.gains(0.10f, CrossfadeStyle.BASS_SWAP)
        assertEquals(1f, early.outgoing, 0.001f)
        assertTrue(early.incoming > 0f && early.incoming < 0.35f)
        assertEquals(CrossfadeStyle.SMOOTH, CrossfadeStyle.fromId("unknown"))
        assertEquals(CrossfadeStyle.BASS_SWAP, CrossfadeStyle.fromId("bass_swap"))
    }
}
