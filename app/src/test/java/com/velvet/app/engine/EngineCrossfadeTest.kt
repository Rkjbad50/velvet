package com.velvet.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineCrossfadeTest {

    @Test
    fun `smooth curve follows Aeri smoothstep and linear is identity`() {
        assertEquals(0f, EngineFades.curve(EngineFadeStyle.SMOOTH, 0f), 0.001f)
        assertEquals(0.5f, EngineFades.curve(EngineFadeStyle.SMOOTH, 0.5f), 0.001f)
        assertEquals(1f, EngineFades.curve(EngineFadeStyle.SMOOTH, 1f), 0.001f)
        // Smoothstep eases in slower than linear at 0.25 (3*0.25^2 - 2*0.25^3 = 0.15625)
        assertEquals(0.15625f, EngineFades.curve(EngineFadeStyle.SMOOTH, 0.25f), 0.001f)
        assertEquals(0.25f, EngineFades.curve(EngineFadeStyle.LINEAR, 0.25f), 0.001f)
    }

    @Test
    fun `crossfade plan returns Wait, Prepare, Start, and None accurately`() {
        val fadeMs = 5_000L
        val dur = 180_000L

        assertEquals(EngineCrossfadePlan.Step.None, EngineCrossfadePlan.step(0L, 100_000L, dur))
        assertEquals(EngineCrossfadePlan.Step.None, EngineCrossfadePlan.step(fadeMs, 179_500L, dur))
        // Too-short song (<= 2 * fadeMs)
        assertEquals(EngineCrossfadePlan.Step.None, EngineCrossfadePlan.step(fadeMs, 0L, 9_000L))

        val wait = EngineCrossfadePlan.step(fadeMs, 100_000L, dur)
        assertTrue(wait is EngineCrossfadePlan.Step.Wait)

        val prep = EngineCrossfadePlan.step(fadeMs, 170_000L, dur)
        assertTrue(prep is EngineCrossfadePlan.Step.Prepare)

        val start = EngineCrossfadePlan.step(fadeMs, 176_000L, dur)
        assertTrue(start is EngineCrossfadePlan.Step.Start)
        assertEquals(3_900L, (start as EngineCrossfadePlan.Step.Start).lengthMs)
    }
}
