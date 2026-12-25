package com.velvet.app.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class UhqUpscalerProcessorTest {

    @Test
    fun offModeIsBitExactPassthrough() {
        val dsp = UhqUpscalerProcessor()
        dsp.mode = UhqUpscalerProcessor.Mode.OFF
        val input = FloatArray(512) { i -> sin(2.0 * PI * 440.0 * i / 48000.0).toFloat() * 0.5f }
        val output = dsp.processTestBuffer(input, sampleRate = 48_000, channels = 2)
        assertArrayEquals(input, output, 0f)
    }

    @Test
    fun softLimiterPreventsClippingAndProducesNoNaN() {
        val dsp = UhqUpscalerProcessor()
        dsp.mode = UhqUpscalerProcessor.Mode.STUDIO_VIVID
        dsp.sourceBitrateKbps = 96
        val input = FloatArray(2048) { i ->
            when {
                i == 10 -> Float.NaN
                i == 11 -> Float.POSITIVE_INFINITY
                else -> sin(2.0 * PI * 9000.0 * i / 48000.0).toFloat() * 1.4f
            }
        }
        val output = dsp.processTestBuffer(input, sampleRate = 48_000, channels = 2)
        var maxAbs = 0f
        for (sample in output) {
            assertTrue("Sample must be finite", sample.isFinite())
            maxAbs = maxOf(maxAbs, abs(sample))
        }
        assertTrue("Expected ceiling <= ${UhqUpscalerProcessor.LIMITER_CEILING}, got $maxAbs", maxAbs <= UhqUpscalerProcessor.LIMITER_CEILING + 0.001f)
    }

    @Test
    fun highFrequencySignalGetsMeasuredLiftInActiveModes() {
        val sampleRate = 48_000
        val frames = 2048
        val input = FloatArray(frames * 2) { idx ->
            val frame = idx / 2
            sin(2.0 * PI * 10_000.0 * frame / sampleRate).toFloat() * 0.25f
        }
        fun rms(arr: FloatArray): Double {
            var sum = 0.0
            for (v in arr) sum += v * v
            return sqrt(sum / arr.size)
        }

        val dsp = UhqUpscalerProcessor().apply { sourceBitrateKbps = 128 }
        dsp.mode = UhqUpscalerProcessor.Mode.OFF
        val offRms = rms(dsp.processTestBuffer(input, sampleRate, 2))

        dsp.mode = UhqUpscalerProcessor.Mode.BIT_AIR
        val airRms = rms(dsp.processTestBuffer(input, sampleRate, 2))

        dsp.mode = UhqUpscalerProcessor.Mode.STUDIO_VIVID
        val vividRms = rms(dsp.processTestBuffer(input, sampleRate, 2))

        assertTrue("BIT_AIR should add subtle air lift ($airRms > $offRms)", airRms > offRms)
        assertTrue("STUDIO_VIVID should be slightly livelier than BIT_AIR ($vividRms > $airRms)", vividRms > airRms)
    }

    @Test
    fun adaptiveFactorScalesInverselyWithBitrate() {
        val dsp = UhqUpscalerProcessor()
        val low = dsp.adaptiveFactor(96)
        val mid = dsp.adaptiveFactor(160)
        val high = dsp.adaptiveFactor(256)
        assertTrue("Expected low > mid > high ($low, $mid, $high)", low > mid && mid > high)
        assertEquals(UhqUpscalerProcessor.Mode.OFF, UhqUpscalerProcessor.Mode.fromId("unknown"))
        assertEquals(UhqUpscalerProcessor.Mode.BIT_AIR, UhqUpscalerProcessor.Mode.fromId("bit_air"))
    }

    @Test
    fun handlesMonoAnd44100SampleRateCleanly() {
        val dsp = UhqUpscalerProcessor().apply {
            mode = UhqUpscalerProcessor.Mode.BIT_AIR
            sourceBitrateKbps = 128
        }
        val input = FloatArray(1024) { i -> sin(2.0 * PI * 8000.0 * i / 44100.0).toFloat() * 0.4f }
        val out = dsp.processTestBuffer(input, sampleRate = 44_100, channels = 1)
        assertEquals(input.size, out.size)
        assertTrue(out.all { it.isFinite() && abs(it) <= UhqUpscalerProcessor.LIMITER_CEILING + 0.001f })
    }
}
