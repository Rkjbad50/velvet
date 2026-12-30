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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.Clock
import androidx.media3.common.util.ListenerSet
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

    /** Media3 ListenerSet so MediaSession receives exact `onEvents(this, flags)` on every deck swap. */
    private val listenerSet = ListenerSet<Player.Listener>(
        initial.applicationLooper,
        Clock.DEFAULT,
    ) { listener, flags ->
        listener.onEvents(this, Player.Events(flags))
    }

    var active: ExoPlayer = initial
        private set

    override fun getWrappedPlayer(): Player = active

    // Explicit delegates so MediaSession NEVER reads the stale `initial` player reference cached by ForwardingPlayer.
    override fun getCurrentTimeline(): Timeline = active.currentTimeline
    override fun getCurrentMediaItemIndex(): Int = active.currentMediaItemIndex
    override fun getCurrentPeriodIndex(): Int = active.currentPeriodIndex
    override fun getCurrentMediaItem(): MediaItem? = active.currentMediaItem
    override fun getMediaItemCount(): Int = active.mediaItemCount
    override fun getMediaItemAt(index: Int): MediaItem = active.getMediaItemAt(index)
    override fun getMediaMetadata(): MediaMetadata = active.mediaMetadata
    override fun getPlaylistMetadata(): MediaMetadata = active.playlistMetadata
    override fun getPlaybackState(): Int = active.playbackState
    override fun getPlayWhenReady(): Boolean = active.playWhenReady
    override fun isPlaying(): Boolean = active.isPlaying
    override fun isLoading(): Boolean = active.isLoading
    override fun getCurrentPosition(): Long = active.currentPosition
    override fun getContentPosition(): Long = active.contentPosition
    override fun getBufferedPosition(): Long = active.bufferedPosition
    override fun getContentBufferedPosition(): Long = active.contentBufferedPosition
    override fun getTotalBufferedDuration(): Long = active.totalBufferedDuration
    override fun getDuration(): Long = active.duration
    override fun getContentDuration(): Long = active.contentDuration
    override fun getRepeatMode(): Int = active.repeatMode
    override fun getShuffleModeEnabled(): Boolean = active.shuffleModeEnabled
    override fun getPlaybackParameters(): PlaybackParameters = active.playbackParameters
    override fun getAvailableCommands(): Player.Commands = active.availableCommands
    override fun getPlaybackSuppressionReason(): Int = active.playbackSuppressionReason
    override fun getPlayerError(): PlaybackException? = active.playerError
    override fun getCurrentTracks(): Tracks = active.currentTracks
    override fun getAudioAttributes(): AudioAttributes = active.audioAttributes
    override fun getVolume(): Float = active.volume
    override fun getApplicationLooper() = active.applicationLooper

    override fun play() = active.play()
    override fun pause() = active.pause()
    override fun setPlayWhenReady(playWhenReady: Boolean) { active.playWhenReady = playWhenReady }
    override fun prepare() = active.prepare()
    override fun stop() = active.stop()
    override fun release() = active.release()
    override fun seekTo(positionMs: Long) = active.seekTo(positionMs)
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = active.seekTo(mediaItemIndex, positionMs)
    override fun seekToDefaultPosition() = active.seekToDefaultPosition()
    override fun seekToDefaultPosition(mediaItemIndex: Int) = active.seekToDefaultPosition(mediaItemIndex)
    override fun seekToNext() = active.seekToNext()
    override fun seekToNextMediaItem() = active.seekToNextMediaItem()
    override fun seekToPrevious() = active.seekToPrevious()
    override fun seekToPreviousMediaItem() = active.seekToPreviousMediaItem()
    override fun setRepeatMode(repeatMode: Int) { active.repeatMode = repeatMode }
    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) { active.shuffleModeEnabled = shuffleModeEnabled }
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) { active.playbackParameters = playbackParameters }
    override fun setVolume(volume: Float) { active.volume = volume }
    override fun setMediaItem(mediaItem: MediaItem) = active.setMediaItem(mediaItem)
    override fun setMediaItems(mediaItems: MutableList<MediaItem>) = active.setMediaItems(mediaItems)
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) =
        active.setMediaItems(mediaItems, resetPosition)
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) =
        active.setMediaItems(mediaItems, startIndex, startPositionMs)
    override fun addMediaItem(mediaItem: MediaItem) = active.addMediaItem(mediaItem)
    override fun addMediaItem(index: Int, mediaItem: MediaItem) = active.addMediaItem(index, mediaItem)
    override fun addMediaItems(mediaItems: MutableList<MediaItem>) = active.addMediaItems(mediaItems)
    override fun addMediaItems(index: Int, mediaItems: MutableList<MediaItem>) = active.addMediaItems(index, mediaItems)
    override fun removeMediaItem(index: Int) = active.removeMediaItem(index)
    override fun removeMediaItems(fromIndex: Int, toIndex: Int) = active.removeMediaItems(fromIndex, toIndex)
    override fun clearMediaItems() = active.clearMediaItems()
    override fun moveMediaItem(currentIndex: Int, newIndex: Int) = active.moveMediaItem(currentIndex, newIndex)
    override fun hasNextMediaItem(): Boolean = active.hasNextMediaItem()
    override fun hasPreviousMediaItem(): Boolean = active.hasPreviousMediaItem()
    override fun isCurrentMediaItemDynamic(): Boolean = active.isCurrentMediaItemDynamic
    override fun isCurrentMediaItemLive(): Boolean = active.isCurrentMediaItemLive
    override fun isCurrentMediaItemSeekable(): Boolean = active.isCurrentMediaItemSeekable

    /** Relays events strictly from the CURRENT [active] deck to all listeners (including MediaSession). */
    private val relay = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) =
            listenerSet.sendEvent(Player.EVENT_TIMELINE_CHANGED) { it.onTimelineChanged(timeline, reason) }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) =
            listenerSet.sendEvent(Player.EVENT_MEDIA_ITEM_TRANSITION) { it.onMediaItemTransition(mediaItem, reason) }

        override fun onTracksChanged(tracks: Tracks) =
            listenerSet.sendEvent(Player.EVENT_TRACKS_CHANGED) { it.onTracksChanged(tracks) }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) =
            listenerSet.sendEvent(Player.EVENT_MEDIA_METADATA_CHANGED) { it.onMediaMetadataChanged(mediaMetadata) }

        override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) =
            listenerSet.sendEvent(Player.EVENT_PLAYLIST_METADATA_CHANGED) { it.onPlaylistMetadataChanged(mediaMetadata) }

        override fun onIsLoadingChanged(isLoading: Boolean) =
            listenerSet.sendEvent(Player.EVENT_IS_LOADING_CHANGED) { it.onIsLoadingChanged(isLoading) }

        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) =
            listenerSet.sendEvent(Player.EVENT_AVAILABLE_COMMANDS_CHANGED) { it.onAvailableCommandsChanged(availableCommands) }

        override fun onPlaybackStateChanged(playbackState: Int) =
            listenerSet.sendEvent(Player.EVENT_PLAYBACK_STATE_CHANGED) { it.onPlaybackStateChanged(playbackState) }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
            listenerSet.sendEvent(Player.EVENT_PLAY_WHEN_READY_CHANGED) { it.onPlayWhenReadyChanged(playWhenReady, reason) }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) =
            listenerSet.sendEvent(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED) {
                it.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)
            }

        override fun onIsPlayingChanged(isPlaying: Boolean) =
            listenerSet.sendEvent(Player.EVENT_IS_PLAYING_CHANGED) { it.onIsPlayingChanged(isPlaying) }

        override fun onRepeatModeChanged(repeatMode: Int) =
            listenerSet.sendEvent(Player.EVENT_REPEAT_MODE_CHANGED) { it.onRepeatModeChanged(repeatMode) }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) =
            listenerSet.sendEvent(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) {
                it.onShuffleModeEnabledChanged(shuffleModeEnabled)
            }

        override fun onPlayerError(error: PlaybackException) =
            listenerSet.sendEvent(Player.EVENT_PLAYER_ERROR) { it.onPlayerError(error) }

        override fun onPlayerErrorChanged(error: PlaybackException?) =
            listenerSet.sendEvent(Player.EVENT_PLAYER_ERROR) { it.onPlayerErrorChanged(error) }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) = listenerSet.sendEvent(Player.EVENT_POSITION_DISCONTINUITY) {
            it.onPositionDiscontinuity(oldPosition, newPosition, reason)
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) =
            listenerSet.sendEvent(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED) {
                it.onPlaybackParametersChanged(playbackParameters)
            }

        override fun onAudioSessionIdChanged(audioSessionId: Int) =
            listenerSet.sendEvent(Player.EVENT_AUDIO_SESSION_ID) { it.onAudioSessionIdChanged(audioSessionId) }

        override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) =
            listenerSet.sendEvent(Player.EVENT_AUDIO_ATTRIBUTES_CHANGED) { it.onAudioAttributesChanged(audioAttributes) }
    }

    init {
        initial.addListener(relay)
    }

    override fun addListener(listener: Player.Listener) {
        listenerSet.add(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listenerSet.remove(listener)
    }

    /**
     * Exact Aeri Mobile `SwapPlayer.swap()` sequence:
     * 1. Detach listeners & relay from `old`, let go of audio focus, set `pauseAtEndOfMediaItems = true`.
     * 2. Hand over repeat/shuffle/speed/noisy/audio focus to `next`.
     * 3. Swap `active = next`, attach listeners & relay.
     * 4. Queue full transition events + `flushEvents()` so `MediaSession` & UI update IMMEDIATELY.
     */
    fun swapTo(next: ExoPlayer): ExoPlayer {
        val old = active
        val oldPos = positionInfoOf(old)
        val oldPlayWhenReady = old.playWhenReady

        detachListeners(old)
        old.removeListener(relay)
        old.setAudioAttributes(old.audioAttributes, /* handleAudioFocus = */ false)
        old.pauseAtEndOfMediaItems = true

        next.repeatMode = old.repeatMode
        next.shuffleModeEnabled = old.shuffleModeEnabled
        next.playbackParameters = old.playbackParameters
        next.setHandleAudioBecomingNoisy(true)
        next.pauseAtEndOfMediaItems = false
        next.setAudioAttributes(old.audioAttributes, /* handleAudioFocus = */ true)
        next.playWhenReady = oldPlayWhenReady

        active = next
        attachListeners(next)
        next.addListener(relay)

        val newPos = positionInfoOf(next)
        val newTimeline = next.currentTimeline
        val newItem = next.currentMediaItem
        val newMetadata = next.mediaMetadata
        val newState = next.playbackState
        val newPlaying = next.isPlaying
        val newTracks = next.currentTracks
        val newSessionId = next.audioSessionId

        listenerSet.queueEvent(Player.EVENT_TIMELINE_CHANGED) {
            it.onTimelineChanged(newTimeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
        }
        listenerSet.queueEvent(Player.EVENT_POSITION_DISCONTINUITY) {
            it.onPositionDiscontinuity(oldPos, newPos, Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        }
        listenerSet.queueEvent(Player.EVENT_MEDIA_ITEM_TRANSITION) {
            it.onMediaItemTransition(newItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        }
        listenerSet.queueEvent(Player.EVENT_MEDIA_METADATA_CHANGED) {
            it.onMediaMetadataChanged(newMetadata)
        }
        listenerSet.queueEvent(Player.EVENT_TRACKS_CHANGED) {
            it.onTracksChanged(newTracks)
        }
        listenerSet.queueEvent(Player.EVENT_PLAYBACK_STATE_CHANGED) {
            it.onPlaybackStateChanged(newState)
        }
        listenerSet.queueEvent(Player.EVENT_PLAY_WHEN_READY_CHANGED) {
            it.onPlayWhenReadyChanged(oldPlayWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        }
        listenerSet.queueEvent(Player.EVENT_IS_PLAYING_CHANGED) {
            it.onIsPlayingChanged(newPlaying)
        }
        listenerSet.queueEvent(Player.EVENT_AUDIO_SESSION_ID) {
            it.onAudioSessionIdChanged(newSessionId)
        }
        listenerSet.flushEvents()
        return old
    }

    private fun positionInfoOf(p: ExoPlayer): Player.PositionInfo = Player.PositionInfo(
        p.currentMediaItem?.mediaId,
        p.currentMediaItemIndex,
        p.currentMediaItem,
        null,
        p.currentPeriodIndex,
        p.currentPosition.coerceAtLeast(0L),
        p.contentPosition.coerceAtLeast(0L),
        p.currentAdGroupIndex,
        p.currentAdIndexInAdGroup,
    )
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
