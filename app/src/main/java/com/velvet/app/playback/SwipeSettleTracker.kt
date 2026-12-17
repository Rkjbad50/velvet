package com.velvet.app.playback

/**
 * Tracks a swipe-initiated track advance from finger release until the target track
 * becomes active or a timeout elapses.
 *
 * `PlayerConnection.next()` coalesces taps over [RunwayPolicy.NEXT_COALESCE_WINDOW_MS] (150ms),
 * so checking `current?.id == target.id` synchronously after `next()` always fails. Using an
 * explicit settle tracker avoids premature snap-back during async autoplay refills.
 */
class SwipeSettleTracker(
    private val timeoutMs: Long = 2_500L,
) {
    enum class Outcome { IDLE, PENDING, SETTLED, TIMED_OUT }

    private var targetId: String? = null
    private var startedAtMs: Long = 0L

    val isPending: Boolean get() = targetId != null

    /** Begin tracking when the user completes a swipe gesture. [targetId] may be null if unknown. */
    fun begin(targetId: String?, nowMs: Long) {
        this.targetId = targetId ?: PENDING_WITHOUT_TARGET
        startedAtMs = nowMs
    }

    /**
     * Evaluate settle state on song changes or timeout checks.
     * Returns [Outcome.SETTLED] when the target track arrives (or any new track when target was unknown),
     * [Outcome.TIMED_OUT] once [timeoutMs] elapses, or [Outcome.PENDING] while still waiting.
     */
    fun onSongChanged(currentId: String?, nowMs: Long): Outcome {
        val target = targetId ?: return Outcome.IDLE
        if (currentId != null && currentId == target) {
            clear()
            return Outcome.SETTLED
        }
        if (target == PENDING_WITHOUT_TARGET && currentId != null) {
            clear()
            return Outcome.SETTLED
        }
        if (nowMs - startedAtMs >= timeoutMs) {
            clear()
            return Outcome.TIMED_OUT
        }
        return Outcome.PENDING
    }

    fun cancel() = clear()

    private fun clear() {
        targetId = null
        startedAtMs = 0L
    }

    private companion object {
        const val PENDING_WITHOUT_TARGET = "\u0000no-target"
    }
}
