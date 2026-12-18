package com.velvet.app.ui

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure Kotlin colour & contrast math for the Accent Colour Wheel (no Compose / Android deps).
 */
object AccentMath {
    const val MIN_SAT = 0.05f
    const val MIN_VALUE = 0.35f
    const val DARK_SURFACE_ARGB = 0xFF16191E.toInt()
    const val LIGHT_SURFACE_ARGB = 0xFFFFFFFF.toInt()
    const val MIN_CONTRAST_RATIO = 4.5

    fun clampHsv(hue: Float, sat: Float, value: Float): Triple<Float, Float, Float> {
        val h = ((hue % 360f) + 360f) % 360f
        val s = sat.coerceIn(MIN_SAT, 1f)
        val v = value.coerceIn(MIN_VALUE, 1f)
        return Triple(h, s, v)
    }

    fun parseHexOrNull(raw: String): Int? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("#")) return null
        val hex = trimmed.substring(1)
        return when (hex.length) {
            3 -> {
                val r = hex[0].digitToIntOrNull(16) ?: return null
                val g = hex[1].digitToIntOrNull(16) ?: return null
                val b = hex[2].digitToIntOrNull(16) ?: return null
                (0xFF shl 24) or ((r * 17) shl 16) or ((g * 17) shl 8) or (b * 17)
            }
            6 -> {
                val rgb = hex.toIntOrNull(16) ?: return null
                (0xFF shl 24) or (rgb and 0xFFFFFF)
            }
            else -> null
        }
    }

    fun argbToHex(argb: Int): String =
        String.format(Locale.US, "#%06X", argb and 0xFFFFFF)

    fun hsvToArgb(hue: Float, sat: Float, value: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val s = sat.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((rp + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((gp + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((bp + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun argbToHsv(argb: Int): FloatArray {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val hue = when {
            delta <= 1e-6f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }.let { ((it % 360f) + 360f) % 360f }
        val sat = if (maxC <= 1e-6f) 0f else delta / maxC
        return floatArrayOf(hue, sat, maxC)
    }

    fun srgbToLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    fun linearToSrgb(c: Double): Double =
        if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055

    fun relativeLuminance(argb: Int): Double {
        val r = srgbToLinear(((argb ushr 16) and 0xFF) / 255.0)
        val g = srgbToLinear(((argb ushr 8) and 0xFF) / 255.0)
        val b = srgbToLinear((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(argb1: Int, argb2: Int): Double {
        val l1 = relativeLuminance(argb1)
        val l2 = relativeLuminance(argb2)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    data class Oklch(val l: Double, val c: Double, val hDeg: Double)

    fun argbToOklch(argb: Int): Oklch {
        val r = srgbToLinear(((argb ushr 16) and 0xFF) / 255.0)
        val g = srgbToLinear(((argb ushr 8) and 0xFF) / 255.0)
        val b = srgbToLinear((argb and 0xFF) / 255.0)

        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)

        val okL = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val okA = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val okB = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s

        val chroma = hypot(okA, okB)
        val hDeg = ((atan2(okB, okA) * 180.0 / PI) + 360.0) % 360.0
        return Oklch(okL, chroma, hDeg)
    }

    private fun oklchToLinearSrgb(l: Double, c: Double, hRad: Double): Triple<Double, Double, Double> {
        val a = c * cos(hRad)
        val b = c * sin(hRad)

        val l_ = l + 0.3963377774 * a + 0.2158037573 * b
        val m_ = l - 0.1055613458 * a - 0.0638541728 * b
        val s_ = l - 0.0894841775 * a - 1.2914855480 * b

        val l3 = l_ * l_ * l_
        val m3 = m_ * m_ * m_
        val s3 = s_ * s_ * s_

        val r = +4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3
        val g = -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3
        val bl = -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3
        return Triple(r, g, bl)
    }

    private fun inSrgbGamut(r: Double, g: Double, b: Double): Boolean =
        r >= -1e-5 && r <= 1.0 + 1e-5 &&
            g >= -1e-5 && g <= 1.0 + 1e-5 &&
            b >= -1e-5 && b <= 1.0 + 1e-5

    private fun oklchToGamutArgb(okL: Double, targetC: Double, hRad: Double): Int {
        val clampedL = okL.coerceIn(0.0, 1.0)
        val (r0, g0, b0) = oklchToLinearSrgb(clampedL, targetC, hRad)
        val (r, g, b) = if (inSrgbGamut(r0, g0, b0)) {
            Triple(r0, g0, b0)
        } else {
            var lo = 0.0
            var hi = targetC
            repeat(12) {
                val mid = (lo + hi) * 0.5
                val (rm, gm, bm) = oklchToLinearSrgb(clampedL, mid, hRad)
                if (inSrgbGamut(rm, gm, bm)) lo = mid else hi = mid
            }
            oklchToLinearSrgb(clampedL, lo, hRad)
        }
        val sr = (linearToSrgb(r.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        val sg = (linearToSrgb(g.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        val sb = (linearToSrgb(b.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (sr shl 16) or (sg shl 8) or sb
    }

    /**
     * Adapts a custom "#RRGGBB" colour in OKLCH space so it achieves >= 4.5:1 contrast against
     * [surfaceArgb], preserving hue and returning the raw colour unchanged if it already passes.
     */
    fun adaptAccentArgb(
        rawHex: String,
        dark: Boolean,
        surfaceArgb: Int = if (dark) DARK_SURFACE_ARGB else LIGHT_SURFACE_ARGB,
    ): Int {
        val rawArgb = parseHexOrNull(rawHex)
            ?: return if (dark) 0xFFC084FC.toInt() else 0xFF9333EA.toInt()
        if (contrastRatio(rawArgb, surfaceArgb) >= MIN_CONTRAST_RATIO) {
            return rawArgb
        }
        val oklch = argbToOklch(rawArgb)
        val hRad = oklch.hDeg * PI / 180.0
        var bestArgb = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()

        if (dark) {
            var lo = oklch.l
            var hi = 1.0
            repeat(14) {
                val mid = (lo + hi) * 0.5
                val cand = oklchToGamutArgb(mid, oklch.c, hRad)
                if (contrastRatio(cand, surfaceArgb) >= MIN_CONTRAST_RATIO) {
                    bestArgb = cand
                    hi = mid
                } else {
                    lo = mid
                }
            }
            if (contrastRatio(bestArgb, surfaceArgb) < MIN_CONTRAST_RATIO) {
                bestArgb = oklchToGamutArgb(min(1.0, hi + 0.02), oklch.c, hRad)
            }
        } else {
            var lo = 0.0
            var hi = oklch.l
            repeat(14) {
                val mid = (lo + hi) * 0.5
                val cand = oklchToGamutArgb(mid, oklch.c, hRad)
                if (contrastRatio(cand, surfaceArgb) >= MIN_CONTRAST_RATIO) {
                    bestArgb = cand
                    lo = mid
                } else {
                    hi = mid
                }
            }
            if (contrastRatio(bestArgb, surfaceArgb) < MIN_CONTRAST_RATIO) {
                bestArgb = oklchToGamutArgb(max(0.0, lo - 0.02), oklch.c, hRad)
            }
        }
        return bestArgb
    }

    /** Pure 150ms throttle helper for wheel drag commits. */
    class DragCommitThrottler(private val windowMs: Long = 150L) {
        private var lastCommitMs: Long = Long.MIN_VALUE
        private var pendingValue: String? = null

        fun onEvent(nowMs: Long, value: String): String? {
            if (lastCommitMs == Long.MIN_VALUE || nowMs - lastCommitMs >= windowMs) {
                lastCommitMs = nowMs
                pendingValue = null
                return value
            }
            pendingValue = value
            return null
        }

        fun flush(): String? {
            val pending = pendingValue ?: return null
            pendingValue = null
            return pending
        }
    }
}
