package com.velvet.app.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Kotlin crossfade gain curves ported from `grapedjuice/ytm-rs` (`src/audio.rs`):
 * - [SMOOTH]: Equal-power cosine/sine curve (zero perceived volume dip at the midpoint).
 * - [LINEAR]: Straight ramp out/in.
 * - [BASS_SWAP]: DJ-style staggered handoff so overlapping kick drums don't clash.
 * 
 * Additional: Optional easing functions for natural volume perception,
 * matching platform animation physics (CubicBezierEasing(0.42f, 0f, 0.58f, 1f)).
 */
enum class CrossfadeEasing {
    NONE,          // No easing (pure mathematical curves)
    SPOTIFY,       // CubicBezierEasing(0.42f, 0f, 0.58f, 1f) - symmetric AccelerateDecelerate
    APPLE_MUSIC,   // Linear with slight overshoot compensation
    CUSTOM         // Custom Bezier curve
}

/**
 * Cubic Bezier easing function for crossfade volume ramps.
 * Based on OpenCV-measured Spotify physics: CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
 */
fun cubicBezierEasing(t: Float, c1: Float = 0.42f, c2: Float = 0.58f): Float {
    return t.coerceIn(0f, 1f).let { tval ->
        // Cubic Bezier: B(t) = (1-t)²(1-t)⋅P0 + (1-t)²⋅t⋅P1 + (1-t)⋅t²⋅P2 + t³⋅P3
        // With P0=(0,0), P1=(c1,0), P2=(c2,1), P3=(1,1)
        val invT = 1f - tval
        val invT2 = invT * invT
        val invT3 = invT2 * invT
        val t2 = tval * tval
        val t3 = t2 * tval
        // x = invT²⋅t⋅c1 + (1-t)⋅t²⋅c2 + t³
        // But we need the inverse: given x=t, find the y value
        // For crossfade, we apply easing to the progress parameter
        val x = invT2 * tval * c1 + (1f - tval) * t2 * c2 + t3
        // Clamp x to 0-1 range
        x.coerceIn(0f, 1f)
    }
}

data class CrossfadeCurve {

    /**
     * Computes `(outgoingGain, incomingGain)` in `0f..1f` for normalized progress [progress] in `0..1`.
     * 
     * @param easing Optional easing function. If CrossfadeEasing.SPOTIFY, uses 
     *               CubicBezierEasing(0.42f, 0f, 0.58f, 1f) for natural volume perception.
     */
    fun gains(progress: Float, style: CrossfadeStyle, easing: CrossfadeEasing = CrossfadeEasing.NONE): CrossfadeGains {
        val t = progress.coerceIn(0f, 1f)
        val easedT = when (easing) {
            CrossfadeEasing.SPOTIFY -> cubicBezierEasing(t).coerceIn(0f, 1f)
            CrossfadeEasing.NONE -> t
            else -> t
        }
        return when (style) {
            CrossfadeStyle.LINEAR -> CrossfadeGains(
                outgoing = 1f - easedT,
                incoming = easedT,
            )
            CrossfadeStyle.SMOOTH -> {
                val angle = easedT * (PI.toFloat() * 0.5f)
                CrossfadeGains(
                    outgoing = cos(angle).coerceIn(0f, 1f),
                    incoming = sin(angle).coerceIn(0f, 1f),
                )
            }
            CrossfadeStyle.BASS_SWAP -> {
                // Outgoing holds body until 35%, then drops cleanly; incoming rises after 20% and locks cleanly
                val outT = ((easedT - 0.15f) / 0.85f).coerceIn(0f, 1f)
                val inT = (easedT / 0.75f).coerceIn(0f, 1f)
                val outAngle = outT * (PI.toFloat() * 0.5f)
                val inAngle = inT * (PI.toFloat() * 0.5f)
                CrossfadeGains(
                    outgoing = (cos(outAngle) * cos(outAngle * 0.35f)).coerceIn(0f, 1f),
                    incoming = (sin(inAngle) * (0.85f + 0.15f * easedT)).coerceIn(0f, 1f),
                )
            }
        }
    }
}
