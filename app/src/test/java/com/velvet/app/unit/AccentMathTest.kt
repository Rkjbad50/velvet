package com.velvet.app.unit

import com.velvet.app.ui.AccentMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class AccentMathTest {

    @Test
    fun hsvHexRoundTrip_withinOneChannelStepFor1000RandomValues() {
        val rng = Random(42)
        repeat(1000) {
            val h = rng.nextFloat() * 360f
            val s = AccentMath.MIN_SAT + rng.nextFloat() * (1f - AccentMath.MIN_SAT)
            val v = AccentMath.MIN_VALUE + rng.nextFloat() * (1f - AccentMath.MIN_VALUE)
            val argb1 = AccentMath.hsvToArgb(h, s, v)
            val hex = AccentMath.argbToHex(argb1)
            val parsed = AccentMath.parseHexOrNull(hex)!!
            val backHsv = AccentMath.argbToHsv(parsed)
            val argb2 = AccentMath.hsvToArgb(backHsv[0], backHsv[1], backHsv[2])

            val dr = abs(((argb1 ushr 16) and 0xFF) - ((argb2 ushr 16) and 0xFF))
            val dg = abs(((argb1 ushr 8) and 0xFF) - ((argb2 ushr 8) and 0xFF))
            val db = abs((argb1 and 0xFF) - (argb2 and 0xFF))
            assertTrue("R diff $dr", dr <= 1)
            assertTrue("G diff $dg", dg <= 1)
            assertTrue("B diff $db", db <= 1)
        }
    }

    @Test
    fun clampConstants_enforceMinSatAndMinValue() {
        val (h, s, v) = AccentMath.clampHsv(-30f, 0.01f, 0.1f)
        assertEquals(330f, h, 0.01f)
        assertEquals(AccentMath.MIN_SAT, s, 0.0001f)
        assertEquals(AccentMath.MIN_VALUE, v, 0.0001f)
    }

    @Test
    fun throttleHelper_commitsAt0And160AndFinal() {
        val throttler = AccentMath.DragCommitThrottler(150L)
        assertEquals("#111111", throttler.onEvent(0L, "#111111"))
        assertNull(throttler.onEvent(40L, "#222222"))
        assertNull(throttler.onEvent(80L, "#333333"))
        assertEquals("#444444", throttler.onEvent(160L, "#444444"))
        assertNull(throttler.onEvent(200L, "#555555"))
        assertEquals("#555555", throttler.flush())
    }

    @Test
    fun adaptAccent_guarantees45ContrastAcrossFullWheelGridInBothThemes() {
        var darkFailures = 0
        var lightFailures = 0
        for (hDeg in 0 until 360 step 15) {
            for (sStep in 1..10) {
                val sat = (sStep / 10f).coerceAtLeast(AccentMath.MIN_SAT)
                for (vStep in 4..10) {
                    val value = (vStep / 10f).coerceAtLeast(AccentMath.MIN_VALUE)
                    val hex = AccentMath.argbToHex(AccentMath.hsvToArgb(hDeg.toFloat(), sat, value))
                    val darkAdapted = AccentMath.adaptAccentArgb(hex, dark = true)
                    val lightAdapted = AccentMath.adaptAccentArgb(hex, dark = false)
                    if (AccentMath.contrastRatio(darkAdapted, AccentMath.DARK_SURFACE_ARGB) < 4.5) darkFailures++
                    if (AccentMath.contrastRatio(lightAdapted, AccentMath.LIGHT_SURFACE_ARGB) < 4.5) lightFailures++
                }
            }
        }
        assertEquals(0, darkFailures)
        assertEquals(0, lightFailures)
    }

    @Test
    fun adaptAccent_preservesHueAndReturnsPassingColoursUnchanged() {
        val cases = listOf(
            "#FFFF00" to false, // pure yellow on light
            "#00FFFF" to false, // cyan on light
            "#F2FBFF" to false, // pale on light
            "#000059" to true,  // dark blue on dark
        )
        for ((hex, dark) in cases) {
            val surface = if (dark) AccentMath.DARK_SURFACE_ARGB else AccentMath.LIGHT_SURFACE_ARGB
            val rawOklch = AccentMath.argbToOklch(AccentMath.parseHexOrNull(hex)!!)
            val adapted = AccentMath.adaptAccentArgb(hex, dark, surface)
            assertTrue(AccentMath.contrastRatio(adapted, surface) >= 4.5)
            val adaptedOklch = AccentMath.argbToOklch(adapted)
            if (rawOklch.c > 0.04) {
                val dh = abs(rawOklch.hDeg - adaptedOklch.hDeg).let { minOf(it, 360.0 - it) }
                assertTrue("Hue shifted $dh deg for $hex", dh <= 6.0)
            }
        }

        // Already passing colour returned unchanged
        val passingHex = "#9333EA"
        assertEquals(
            AccentMath.parseHexOrNull(passingHex)!!,
            AccentMath.adaptAccentArgb(passingHex, dark = false, surfaceArgb = AccentMath.LIGHT_SURFACE_ARGB),
        )
    }
}
