/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * Crossfade curve, planning state machine, and dual-player fade ramp ported directly from
 * Aeri Mobile's player/Fades.kt and player/Crossfader.kt.
 */
package com.velvet.app.engine

import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.velvet.app.VelvetApp
import com.velvet.app.diagnostics.DiagnosticsLogger

internal enum class EngineFadeStyle {
    LINEAR,
    SMOOTH;

    companion object {
        fun fromName(raw: String?): EngineFadeStyle =
            if (raw.equals("LINEAR", ignoreCase = true)) LINEAR else SMOOTH
    }
}

/** Pure fade curve and duration math ported directly from Aeri Mobile's `Fades.kt`. */
internal object EngineFades {
    const val MAX_SECS = 12

    fun curve(style: EngineFadeStyle, x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return when (style) {
            EngineFadeStyle.LINEAR -> t
            EngineFadeStyle.SMOOTH -> t * t * (3f - 2f * t)
        }
    }

    fun lengthMs(secs: Int, speed: Float = 1f): Long =
        (secs.coerceIn(0, MAX_SECS) * 1000L * speed.coerceAtLeast(0.1f).toDouble()).toLong()
}

/** Pure crossfade scheduling state machine ported directly from Aeri Mobile's `CrossfadePlan`. */
internal object EngineCrossfadePlan {
    const val READY_AHEAD_MS = 10_000L
    const val TOO_LATE_MS = 1_000L
    const val END_MARGIN_MS = 100L

    sealed interface Step {
        data object None : Step
        data class Wait(val ms: Long) : Step
        data class Prepare(val ms: Long) : Step
        data class Start(val lengthMs: Long) : Step
    }

    fun step(lengthMs: Long, positionMs: Long, durationMs: Long, speed: Float = 1f): Step {
        if (lengthMs <= 0L || durationMs <= 0L) return Step.None
        val left = durationMs - positionMs
        if (left <= TOO_LATE_MS || durationMs <= 2L * lengthMs) return Step.None
        val until = ((left - lengthMs) / speed.coerceAtLeast(0.1f)).toLong()
        return when {
            until <= 0L -> Step.Start(minOf(lengthMs, left - END_MARGIN_MS).coerceAtLeast(0L))
            until <= READY_AHEAD_MS -> Step.Prepare(until)
            else -> Step.Wait(until - READY_AHEAD_MS)
        }
    }
}

/**
 * Aeri-style crossfader for [EnginePlaybackService].
 * Smoothly fades out the outgoing track and fades in a second [ExoPlayer] playing the next
 * track using [EngineFades.curve], then hands playback cleanly back to the main player.
 */
@OptIn(UnstableApi::class)
internal class EngineCrossfader(
    private val mainPlayer: ExoPlayer,
    private val mainHandler: Handler,
    private val createSparePlayer: () -> ExoPlayer,
) {
    private var spare: ExoPlayer? = null
    private var preparedNextIndex: Int = -1
    private var fadeStartElapsedMs: Long = 0L
    private var fadeDurationMs: Long = 0L
    private var isFading: Boolean = false
    private var fadeStyle: EngineFadeStyle = EngineFadeStyle.SMOOTH

    private val planRunnable = Runnable { schedule() }
    private val rampRunnable = Runnable { tickRamp() }

    fun schedule() {
        mainHandler.removeCallbacks(planRunnable)
        if (isFading) return
        val eq = runCatching { VelvetApp.library.data.value.eq }.getOrNull() ?: return
        val secs = eq.crossfadeSeconds
        fadeStyle = EngineFadeStyle.fromName(eq.crossfadeStyle)
        if (secs <= 0 || !mainPlayer.isPlaying || mainPlayer.repeatMode == Player.REPEAT_MODE_ONE) {
            releaseSpare()
            return
        }
        val nextIdx = nextIndexOrMinusOne()
        if (nextIdx < 0) {
            releaseSpare()
            return
        }
        val curItem = mainPlayer.currentMediaItem
        val nextItem = mainPlayer.getMediaItemAt(nextIdx)
        // Skip fade between sequential tracks from the same album (matching Aeri Fades.length).
        val sameAlbumSeq = !mainPlayer.shuffleModeEnabled &&
            nextIdx == mainPlayer.currentMediaItemIndex + 1 &&
            !curItem?.mediaMetadata?.albumTitle.isNullOrBlank() &&
            curItem?.mediaMetadata?.albumTitle == nextItem.mediaMetadata.albumTitle
        if (sameAlbumSeq) {
            releaseSpare()
            return
        }
        val autoEnabled = runCatching { VelvetApp.library.data.value.autoplay }.getOrDefault(true)
        if (EngineQueuePlan.shouldPauseForAutoplayOff(nextItem.engineOrigin(), autoEnabled)) {
            releaseSpare()
            return
        }

        val length = EngineFades.lengthMs(secs, mainPlayer.playbackParameters.speed)
        when (val step = EngineCrossfadePlan.step(length, mainPlayer.currentPosition, mainPlayer.duration, mainPlayer.playbackParameters.speed)) {
            EngineCrossfadePlan.Step.None -> releaseSpare()
            is EngineCrossfadePlan.Step.Wait -> mainHandler.postDelayed(planRunnable, step.ms.coerceIn(250L, 5_000L))
            is EngineCrossfadePlan.Step.Prepare -> {
                prepareSpare(nextIdx, nextItem)
                mainHandler.postDelayed(planRunnable, step.ms.coerceIn(100L, 1_000L))
            }
            is EngineCrossfadePlan.Step.Start -> {
                prepareSpare(nextIdx, nextItem)
                startFade(step.lengthMs, nextIdx)
            }
        }
    }

    private fun prepareSpare(nextIdx: Int, nextItem: MediaItem) {
        if (spare != null && preparedNextIndex == nextIdx) return
        releaseSpare()
        val p = createSparePlayer().apply {
            volume = 0f
            setMediaItem(nextItem)
            prepare()
        }
        spare = p
        preparedNextIndex = nextIdx
        DiagnosticsLogger.i("EngineCrossfade", "Prepared spare for index=$nextIdx id=${nextItem.mediaId}")
    }

    private fun startFade(durationMs: Long, nextIdx: Int) {
        val incoming = spare ?: return
        if (durationMs <= 200L) {
            releaseSpare()
            return
        }
        isFading = true
        fadeStartElapsedMs = SystemClock.elapsedRealtime()
        fadeDurationMs = durationMs
        incoming.volume = 0f
        incoming.playWhenReady = true
        DiagnosticsLogger.i("EngineCrossfade", "Starting crossfade style=$fadeStyle durationMs=$durationMs nextIndex=$nextIdx")
        mainHandler.post(rampRunnable)
    }

    private fun tickRamp() {
        val incoming = spare ?: run {
            finishFade(advanceMain = false)
            return
        }
        if (!mainPlayer.playWhenReady) {
            finishFade(advanceMain = false)
            return
        }
        val elapsed = (SystemClock.elapsedRealtime() - fadeStartElapsedMs).coerceAtLeast(0L)
        val x = (elapsed.toFloat() / fadeDurationMs.toFloat()).coerceIn(0f, 1f)
        val gainIn = EngineFades.curve(fadeStyle, x)
        val gainOut = EngineFades.curve(fadeStyle, 1f - x)
        mainPlayer.volume = gainOut
        incoming.volume = gainIn

        if (x >= 1f) {
            val pos = incoming.currentPosition.coerceAtLeast(0L)
            val idx = preparedNextIndex
            finishFade(advanceMain = true, nextIndex = idx, startPosMs = pos)
        } else {
            mainHandler.postDelayed(rampRunnable, 50L)
        }
    }

    private fun finishFade(advanceMain: Boolean, nextIndex: Int = -1, startPosMs: Long = 0L) {
        mainHandler.removeCallbacks(rampRunnable)
        isFading = false
        mainPlayer.volume = 1f
        if (advanceMain && nextIndex in 0 until mainPlayer.mediaItemCount) {
            mainPlayer.seekTo(nextIndex, startPosMs)
            mainPlayer.prepare()
            mainPlayer.playWhenReady = true
            DiagnosticsLogger.i("EngineCrossfade", "Completed crossfade handoff to index=$nextIndex posMs=$startPosMs")
        }
        releaseSpare()
    }

    fun cancel() {
        mainHandler.removeCallbacks(planRunnable)
        mainHandler.removeCallbacks(rampRunnable)
        if (isFading) {
            isFading = false
            mainPlayer.volume = 1f
        }
        releaseSpare()
    }

    private fun releaseSpare() {
        spare?.runCatching { release() }
        spare = null
        preparedNextIndex = -1
    }

    private fun nextIndexOrMinusOne(): Int {
        val timeline = mainPlayer.currentTimeline
        if (timeline.isEmpty) return -1
        return timeline.getNextWindowIndex(
            mainPlayer.currentMediaItemIndex,
            mainPlayer.repeatMode,
            mainPlayer.shuffleModeEnabled,
        )
    }
}
