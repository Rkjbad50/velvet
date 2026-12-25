package com.velvet.app.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Kotlin crossfade gain curves ported from `grapedjuice/ytm-rs` (`src/audio.rs`):
 * - [SMOOTH]: Equal-power cosine/sine curve (zero perceived volume dip at the midpoint).
 * - [LINEAR]: Straight ramp out/in.
 * - [BASS_SWAP]: DJ-style staggered handoff so overlapping kick drums don't clash.
 */
enum class CrossfadeStyle(val id: String, val label: String) {
    SMOOTH("SMOOTH", "Smooth"),
    LINEAR("LINEAR", "Linear"),
    BASS_SWAP("BASS_SWAP", "Bass Swap");

    companion object {
        fun fromId(raw: String?): CrossfadeStyle =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SMOOTH
    }
}

data class CrossfadeGains(
    val outgoing: Float,
    val incoming: Float,
)

object CrossfadeCurve {

    /**
     * Computes `(outgoingGain, incomingGain)` in `0f..1f` for normalized progress [progress] in `0..1`.
     */
    fun gains(progress: Float, style: CrossfadeStyle): CrossfadeGains {
        val t = progress.coerceIn(0f, 1f)
        return when (style) {
            CrossfadeStyle.LINEAR -> CrossfadeGains(
                outgoing = 1f - t,
                incoming = t,
            )
            CrossfadeStyle.SMOOTH -> {
                val angle = t * (PI.toFloat() * 0.5f)
                CrossfadeGains(
                    outgoing = cos(angle).coerceIn(0f, 1f),
                    incoming = sin(angle).coerceIn(0f, 1f),
                )
            }
            CrossfadeStyle.BASS_SWAP -> {
                // Outgoing holds body until 35%, then drops cleanly; incoming rises after 20% and locks cleanly
                val outT = ((t - 0.15f) / 0.85f).coerceIn(0f, 1f)
                val inT = (t / 0.75f).coerceIn(0f, 1f)
                val outAngle = outT * (PI.toFloat() * 0.5f)
                val inAngle = inT * (PI.toFloat() * 0.5f)
                CrossfadeGains(
                    outgoing = (cos(outAngle) * cos(outAngle * 0.35f)).coerceIn(0f, 1f),
                    incoming = (sin(inAngle) * (0.85f + 0.15f * t)).coerceIn(0f, 1f),
                )
            }
        }
    }
}
