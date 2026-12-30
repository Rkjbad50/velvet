/*
 * Copyright (C) 2026 Aeri Mobile contributors (https://github.com/grapedjuice/aeri-mobile)
 * Adapted for VELVET under GNU General Public License v3.0 (GPL-3.0).
 *
 * True zero-restart dual-player swap crossfade ported from Aeri Mobile's
 * player/Fades.kt, player/Crossfader.kt, and player/SwapPlayer.kt.
 */
package com.velvet.app.engine

import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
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
 * Lightweight Aeri-style `SwapPlayer` so [MediaSession] stays bound to one stable [Player]
 * while the underlying [ExoPlayer] seamlessly trades places during a crossfade.
 *
 * ZERO `seekTo()`, ZERO `prepare()`, ZERO restart when the next track fades in!
 */
@OptIn(UnstableApi::class)
internal class EngineSwapPlayer(
    initial: ExoPlayer,
    private val attachListeners: (ExoPlayer) -> Unit,
    private val detachListeners: (ExoPlayer) -> Unit,
) : ForwardingPlayer(initial) {

    /** Tracks ALL listeners (including MediaSession's internal listeners) so they move with the active deck. */
    private val forwardedListeners = java.util.concurrent.CopyOnWriteArraySet<Player.Listener>()

    var active: ExoPlayer = initial
        private set

    override fun getWrappedPlayer(): Player = active

    override fun addListener(listener: Player.Listener) {
        forwardedListeners.add(listener)
        active.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        forwardedListeners.remove(listener)
        active.removeListener(listener)
    }

    /**
     * Atomically swaps the active deck to [next] (which is already buffered & playing).
     * Re-attaches ALL service + MediaSession listeners onto [next], notifies them of the new
     * timeline/mediaItem/state, and returns the old outgoing player.
     */
    fun swapTo(next: ExoPlayer): ExoPlayer {
        val old = active
        detachListeners(old)
        for (l in forwardedListeners) {
            runCatching { old.removeListener(l) }
        }
        active = next
        attachListeners(next)
        for (l in forwardedListeners) {
            runCatching { next.addListener(l) }
        }
        // Push the new deck's state immediately so MediaSession, UI, notification, and lyrics update.
        val timeline = next.currentTimeline
        val item = next.currentMediaItem
        val state = next.playbackState
        val pwr = next.playWhenReady
        val playing = next.isPlaying
        for (l in forwardedListeners) {
            runCatching {
                l.onTimelineChanged(timeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
                l.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                l.onPlaybackStateChanged(state)
                l.onPlayWhenReadyChanged(pwr, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                l.onIsPlayingChanged(playing)
            }
        }
        return old
    }
}

/**
 * True zero-restart crossfader for [EnginePlaybackService].
 *
 * Flow (matching Aeri Mobile's `Crossfader.kt`):
 * 1. `READY_AHEAD_MS` (10s) before the fade, prepares a spare [ExoPlayer] with the **full queue**
 *    starting at `nextIndex`.
 * 2. When `until <= 0` AND the spare player is `STATE_READY`, swaps the active deck immediately
 *    via [EngineSwapPlayer.swapTo] — the incoming song is now the active track (UI, notification,
 *    lyrics, progress bar all move to it smoothly).
 * 3. Ramps `incoming` volume `0f -> 1f` and `outgoing` tail volume `1f -> 0f` over `durationMs`
 *    using [EngineFades.curve], then stops and releases the tail cleanly.
 * 4. ZERO restart, ZERO gap, ZERO re-resolve!
 */
@OptIn(UnstableApi::class)
internal class EngineCrossfader(
    private val swapPlayer: EngineSwapPlayer,
    private val mainHandler: Handler,
    private val createSparePlayer: () -> ExoPlayer,
    private val onSwapped: (newActive: ExoPlayer) -> Unit,
) {
    private var spare: ExoPlayer? = null
    private var tail: ExoPlayer? = null
    private var preparedNextIndex: Int = -1
    private var preparedQueueCount: Int = -1
    private var fadeStartElapsedMs: Long = 0L
    private var fadeDurationMs: Long = 0L
    private var isFading: Boolean = false
    private var fadeStyle: EngineFadeStyle = EngineFadeStyle.SMOOTH

    private val planRunnable = Runnable { schedule() }
    private val rampRunnable = Runnable { tickRamp() }

    private val mainPlayer: ExoPlayer get() = swapPlayer.active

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
                prepareSpare(nextIdx)
                mainHandler.postDelayed(planRunnable, step.ms.coerceIn(100L, 1_000L))
            }
            is EngineCrossfadePlan.Step.Start -> {
                prepareSpare(nextIdx)
                val ready = spare?.playbackState == Player.STATE_READY
                if (!ready) {
                    // Incoming track is still buffering: wait briefly without fading into silence.
                    val left = mainPlayer.duration - mainPlayer.currentPosition
                    if (left > EngineCrossfadePlan.TOO_LATE_MS + 400L) {
                        mainHandler.postDelayed(planRunnable, 200L)
                    } else {
                        releaseSpare()
                    }
                    return
                }
                startSwapAndFade(step.lengthMs, nextIdx)
            }
        }
    }

    private fun prepareSpare(nextIdx: Int) {
        val count = mainPlayer.mediaItemCount
        if (spare != null && preparedNextIndex == nextIdx && preparedQueueCount == count) return
        releaseSpare()
        val items = (0 until count).map { mainPlayer.getMediaItemAt(it) }
        val p = createSparePlayer().apply {
            repeatMode = mainPlayer.repeatMode
            shuffleModeEnabled = mainPlayer.shuffleModeEnabled
            playbackParameters = mainPlayer.playbackParameters
            volume = 0f
            setMediaItems(items, nextIdx, 0L)
            prepare()
        }
        spare = p
        preparedNextIndex = nextIdx
        preparedQueueCount = count
        DiagnosticsLogger.i("EngineCrossfade", "Prepared spare deck index=$nextIdx count=$count id=${items[nextIdx].mediaId}")
    }

    private fun startSwapAndFade(durationMs: Long, nextIdx: Int) {
        val incoming = spare ?: return
        if (durationMs <= 200L) {
            releaseSpare()
            return
        }
        spare = null
        preparedNextIndex = -1
        preparedQueueCount = -1

        // Start incoming softly BEFORE swapping so audio is already flowing.
        incoming.volume = 0f
        incoming.playWhenReady = true

        // Swap decks atomically: incoming becomes the live active player with ZERO restart!
        val outgoing = swapPlayer.swapTo(incoming)
        onSwapped(incoming)

        tail = outgoing
        isFading = true
        fadeStartElapsedMs = SystemClock.elapsedRealtime()
        fadeDurationMs = durationMs
        DiagnosticsLogger.i("EngineCrossfade", "Swapped decks & fading style=$fadeStyle durationMs=$durationMs nextIndex=$nextIdx")
        mainHandler.post(rampRunnable)
    }

    private fun tickRamp() {
        val outgoing = tail ?: run {
            finishFade()
            return
        }
        val incoming = swapPlayer.active
        if (!incoming.playWhenReady) {
            finishFade()
            return
        }
        val elapsed = (SystemClock.elapsedRealtime() - fadeStartElapsedMs).coerceAtLeast(0L)
        val x = (elapsed.toFloat() / fadeDurationMs.toFloat()).coerceIn(0f, 1f)
        incoming.volume = EngineFades.curve(fadeStyle, x)
        outgoing.volume = EngineFades.curve(fadeStyle, 1f - x)

        if (x >= 1f) {
            finishFade()
        } else {
            mainHandler.postDelayed(rampRunnable, 50L)
        }
    }

    private fun finishFade() {
        mainHandler.removeCallbacks(rampRunnable)
        isFading = false
        swapPlayer.active.volume = 1f
        releaseTail()
        DiagnosticsLogger.i("EngineCrossfade", "Crossfade complete (zero restart)")
        schedule()
    }

    fun cancel() {
        mainHandler.removeCallbacks(planRunnable)
        mainHandler.removeCallbacks(rampRunnable)
        if (isFading) {
            isFading = false
            swapPlayer.active.volume = 1f
        }
        releaseTail()
        releaseSpare()
    }

    private fun releaseSpare() {
        spare?.runCatching { release() }
        spare = null
        preparedNextIndex = -1
        preparedQueueCount = -1
    }

    private fun releaseTail() {
        tail?.runCatching {
            playWhenReady = false
            stop()
            release()
        }
        tail = null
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
