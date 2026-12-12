package com.velvet.app.ui

/**
 * Pure decisions for the queue row swipe underlays. Keeping these out of Compose lets the
 * threshold and visibility rules be verified with JVM tests.
 */
object QueueSwipePolicy {

    /** Left swipe (remove) commit threshold: ~35-40% of row width. */
    const val LEFT_REMOVE_FRACTION = 0.38f

    /** Right swipe (add-to-next) commit threshold: ~30-35% of row width. */
    const val RIGHT_ADD_FRACTION = 0.33f

    /** Minimum commit threshold in dp (about 64dp per spec "short swipe"). */
    const val MIN_THRESHOLD_DP = 64f

    /**
     * Left-swipe commit threshold (remove row). Never smaller than MIN_THRESHOLD_DP.
     */
    fun leftRemoveThresholdPx(rowWidthPx: Float, minThresholdPx: Float): Float =
        maxOf(minThresholdPx, rowWidthPx * LEFT_REMOVE_FRACTION)

    /**
     * Right-swipe commit threshold (add to next). Never smaller than MIN_THRESHOLD_DP.
     */
    fun rightAddThresholdPx(rowWidthPx: Float, minThresholdPx: Float): Float =
        maxOf(minThresholdPx, rowWidthPx * RIGHT_ADD_FRACTION)

    /** Underlays are composed only while the row has a non-zero swipe offset. */
    fun shouldShowUnderlay(offsetPx: Float): Boolean = kotlin.math.abs(offsetPx) > 0.5f

    fun addAlpha(offsetPx: Float, thresholdPx: Float): Float = alpha(offsetPx, thresholdPx)

    fun removeAlpha(offsetPx: Float, thresholdPx: Float): Float = alpha(-offsetPx, thresholdPx)

    private fun alpha(directionalOffsetPx: Float, thresholdPx: Float): Float =
        if (thresholdPx <= 0f) 0f else (directionalOffsetPx / thresholdPx).coerceIn(0f, 1f)

    /**
     * Axis lock per spec: if |dx| > |dy| * 1.25 → HORIZONTAL; if |dy| > touchSlop → VERTICAL;
     * otherwise UNDECIDED (wait for more movement).
     */
    enum class AxisLock { HORIZONTAL, VERTICAL, UNDECIDED }

    fun lockAxis(dx: Float, dy: Float, touchSlop: Float): AxisLock {
        val adx = kotlin.math.abs(dx)
        val ady = kotlin.math.abs(dy)
        if (adx > touchSlop || ady > touchSlop) {
            if (adx > ady * 1.25f) return AxisLock.HORIZONTAL
            if (ady > adx) return AxisLock.VERTICAL
        }
        return AxisLock.UNDECIDED
    }
}
