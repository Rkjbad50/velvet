package com.velvet.app.ui

import kotlin.math.abs

/**
 * Pure gesture decisions for the queue sheet. Keeping these math rules outside Compose makes
 * swipe rebound, drag symmetry and edge auto-scroll verifiable in JVM tests.
 */
object QueueGesturePolicy {

    enum class SwipeAction {
        MOVE_TO_TOP,
        REMOVE,
        SETTLE,
    }

    fun resolveSwipe(offsetPx: Float, thresholdPx: Float): SwipeAction = when {
        offsetPx > thresholdPx -> SwipeAction.MOVE_TO_TOP
        offsetPx < -thresholdPx -> SwipeAction.REMOVE
        else -> SwipeAction.SETTLE
    }

    /**
     * Velocity-aware swipe decision for crisp horizontal flicks without lowering accidental-touch
     * distance floor: fast flicks commit once the row moved at least [minFlingOffsetPx] in the
     * same direction as velocity.
     */
    fun resolveSwipeWithVelocity(
        offsetPx: Float,
        velocityPxPerSec: Float,
        thresholdPx: Float,
        minFlingOffsetPx: Float,
        flingVelocityThresholdPx: Float = 680f,
    ): SwipeAction {
        val byDistance = resolveSwipe(offsetPx, thresholdPx)
        if (byDistance != SwipeAction.SETTLE) return byDistance
        val safeMinOffset = minFlingOffsetPx.coerceAtLeast(0f)
        return when {
            offsetPx >= safeMinOffset && velocityPxPerSec >= flingVelocityThresholdPx -> SwipeAction.MOVE_TO_TOP
            offsetPx <= -safeMinOffset && velocityPxPerSec <= -flingVelocityThresholdPx -> SwipeAction.REMOVE
            else -> SwipeAction.SETTLE
        }
    }

    /**
     * A released swipe first springs a few pixels past zero, then settles. The rebound is always
     * opposite to the drag and bounded so it never looks like a second swipe.
     */
    fun reboundTargetPx(offsetPx: Float, thresholdPx: Float, maxOvershootPx: Float = 8f): Float {
        if (abs(offsetPx) < 1f || thresholdPx <= 0f) return 0f
        val magnitude = (abs(offsetPx) * 0.12f).coerceAtMost(maxOvershootPx)
        return if (offsetPx > 0f) -magnitude else magnitude
    }

    /**
     * Slot changes are measured from the last slot anchor, not from the original press. That keeps
     * up and down thresholds identical after every swap instead of becoming progressively biased.
     */
    fun nextSlotIndex(
        offsetFromAnchorPx: Float,
        currentIndex: Int,
        rowHeightPx: Float,
        itemCount: Int,
        hysteresis: Float = 0.55f,
    ): Int {
        if (rowHeightPx <= 0f || itemCount <= 0) return currentIndex.coerceAtLeast(0)
        val slots = offsetFromAnchorPx / rowHeightPx
        val next = when {
            slots > hysteresis -> currentIndex + 1
            slots < -hysteresis -> currentIndex - 1
            else -> currentIndex
        }
        return next.coerceIn(0, itemCount - 1)
    }

    /** Re-centers the finger offset after a slot swap by exactly one hysteresis step. */
    fun reanchorAfterSwap(
        offsetPx: Float,
        direction: Int,
        rowHeightPx: Float,
        hysteresis: Float = 0.55f,
    ): Float {
        if (direction == 0 || rowHeightPx <= 0f) return offsetPx
        return offsetPx - direction * rowHeightPx * hysteresis
    }

    data class ContinuousDragStep(
        val targetIndex: Int,
        val offsetFromSlotPx: Float,
    )

    /**
     * Advances zero or more drag slot swaps while subtracting full [rowHeightPx] steps per swap.
     * Subtracting 1.0 * rowHeightPx keeps the dragged row's screen Y coordinate 1:1 locked to the
     * finger across every swap while preserving (1 - hysteresis) boundary protection against jitter.
     */
    fun advanceContinuousDrag(
        offsetFromSlotPx: Float,
        currentIndex: Int,
        rowHeightPx: Float,
        itemCount: Int,
        hysteresis: Float = 0.55f,
    ): ContinuousDragStep {
        if (rowHeightPx <= 0f || itemCount <= 1) {
            return ContinuousDragStep(currentIndex.coerceIn(0, (itemCount - 1).coerceAtLeast(0)), offsetFromSlotPx)
        }
        var curIdx = currentIndex.coerceIn(0, itemCount - 1)
        var curOffset = offsetFromSlotPx
        var guard = 0
        while (guard < itemCount) {
            val nextIdx = nextSlotIndex(curOffset, curIdx, rowHeightPx, itemCount, hysteresis)
            if (nextIdx == curIdx) break
            curOffset -= (nextIdx - curIdx) * rowHeightPx
            curIdx = nextIdx
            guard++
        }
        val boundaryLimit = rowHeightPx * 0.25f
        val clampedOffset = when {
            curIdx == 0 && curOffset < -boundaryLimit -> -boundaryLimit
            curIdx == itemCount - 1 && curOffset > boundaryLimit -> boundaryLimit
            else -> curOffset
        }
        return ContinuousDragStep(curIdx, clampedOffset)
    }

    /** Residual translation of the dragged card; clamped so it never jumps a whole row. */
    fun draggedVisualOffset(offsetFromAnchorPx: Float, rowHeightPx: Float): Float {
        if (rowHeightPx <= 0f) return 0f
        val limit = rowHeightPx * 0.55f
        return offsetFromAnchorPx.coerceIn(-limit, limit)
    }

    fun autoScrollSpeedPx(distanceIntoEdgePx: Float, edgeZonePx: Float): Float {
        if (edgeZonePx <= 0f || distanceIntoEdgePx <= 0f) return 0f
        return ((distanceIntoEdgePx / edgeZonePx).coerceIn(0.25f, 1f) * 14f)
    }

    fun canCommitDrag(
        currentVersion: Long,
        startVersion: Long,
        isLocked: Boolean,
        targetIndex: Int,
    ): Boolean = !isLocked && targetIndex >= 0 && currentVersion == startVersion
}
