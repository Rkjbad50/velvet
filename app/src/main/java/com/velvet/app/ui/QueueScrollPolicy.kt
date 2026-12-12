package com.velvet.app.ui

import kotlin.math.abs

/** Pure result of splitting one vertical delta between the sheet and the queue list. */
data class QueueScrollSplit(
    val sheetDeltaPx: Float,
    val listDeltaPx: Float,
)

/** Target state returned by the pure release policy. */
enum class QueueSettleTarget { Hidden, Peek, Expanded }

/** Immutable start-of-touch snapshot locked from pointer-down until fling end. */
data class QueueVerticalSession(
    val startAnchor: QueueSettleTarget,
    val startListAtTop: Boolean,
)

/** Outcome of pre-fling / post-fling arbitration on the nested scroll boundary. */
enum class QueuePostFlingAction {
    None,
    ConsumeAndPin,
    ConsumeAndSettle,
}

/** Result of evaluating one nested pre-scroll or post-scroll vertical delta. */
data class QueueScrollStepResult(
    val nextHeightPx: Float,
    val consumedY: Float,
)

/**
 * Pure gesture arbitration rules for the queue sheet.
 *
 * The sheet should claim a gesture only when the queue list cannot satisfy it first.
 * Keeping these decisions pure makes them unit-testable without a Compose host.
 */
object QueueScrollPolicy {

    /**
     * Splits one vertical delta between sheet travel and list scroll.
     * Positive [sheetDeltaPx] grows the sheet; negative shrinks it.
     * [listDeltaPx] keeps Compose's sign convention: negative scrolls up.
     */
    fun split(
        dy: Float,
        sheetTop: Float,
        listAtTop: Boolean,
        expandedTop: Float,
        hiddenTop: Float,
    ): QueueScrollSplit {
        if (dy < 0f) {
            val room = (sheetTop - expandedTop).coerceAtLeast(0f)
            val sheetUse = minOf(-dy, room)
            val listUse = -dy - sheetUse
            return QueueScrollSplit(
                sheetDeltaPx = sheetUse,
                listDeltaPx = -listUse,
            )
        }
        return if (listAtTop) {
            val sheetUse = minOf(dy, (hiddenTop - sheetTop).coerceAtLeast(0f))
            QueueScrollSplit(sheetDeltaPx = -sheetUse, listDeltaPx = 0f)
        } else {
            QueueScrollSplit(sheetDeltaPx = 0f, listDeltaPx = dy)
        }
    }

    /** Release decision from the spec's start anchor, top edge and vertical velocity. */
    fun settle(
        startAnchor: QueueSettleTarget,
        top: Float,
        velocityY: Float,
        peekTop: Float,
        expandedTop: Float,
        slop: Float = 24f,
        peekDismissDistance: Float = 240f,
        expandedCollapseDistance: Float = 240f,
        hardDismissFling: Float = 3500f,
        dismissFling: Float = 1200f,
        expandFling: Float = -300f,
    ): QueueSettleTarget = when (startAnchor) {
        QueueSettleTarget.Hidden -> QueueSettleTarget.Hidden
        QueueSettleTarget.Peek -> when {
            velocityY <= expandFling -> QueueSettleTarget.Expanded
            top <= peekTop - slop -> QueueSettleTarget.Expanded
            velocityY >= dismissFling -> QueueSettleTarget.Hidden
            top >= peekTop + peekDismissDistance -> QueueSettleTarget.Hidden
            else -> QueueSettleTarget.Peek
        }
        QueueSettleTarget.Expanded -> when {
            velocityY >= hardDismissFling -> QueueSettleTarget.Hidden
            velocityY >= dismissFling -> QueueSettleTarget.Peek
            top >= expandedTop + expandedCollapseDistance -> QueueSettleTarget.Peek
            else -> QueueSettleTarget.Expanded
        }
    }

    /**
     * Strict single-step 3-stop settle policy:
     * - Velocity-independent: gentle drags (>= 24dp-28dp or >= 12% of stage gap) snap cleanly.
     * - Single-step only: starting from Expanded (STATE_FULL) NEVER skips Peek (STATE_HALF) to Hidden.
     */
    fun resolveThreeStopAnchor(
        startAnchor: QueueSettleTarget,
        currentHeightPx: Float,
        velocityY: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
        stepUpThresholdPx: Float = Float.NaN,
        stepDownThresholdPx: Float = Float.NaN,
        density: Float = 1f,
    ): QueueSettleTarget {
        val safeDensity = density.coerceAtLeast(1f)
        val stageGap = (expandedHeightPx - peekHeightPx).coerceAtLeast(1f)
        val resolvedUpThreshold = if (!stepUpThresholdPx.isNaN()) {
            stepUpThresholdPx.coerceAtLeast(1f)
        } else {
            minOf(24f * safeDensity, stageGap * 0.12f).coerceAtLeast(1f)
        }
        val resolvedExpandedDownThreshold = if (!stepUpThresholdPx.isNaN()) {
            stepUpThresholdPx.coerceAtLeast(1f)
        } else {
            minOf(24f * safeDensity, stageGap * 0.12f).coerceAtLeast(1f)
        }
        val resolvedDismissThreshold = if (!stepDownThresholdPx.isNaN()) {
            stepDownThresholdPx.coerceAtLeast(1f)
        } else {
            minOf(24f * safeDensity, (peekHeightPx * 0.12f).coerceAtLeast(1f)).coerceAtLeast(1f)
        }
        val velocityDp = if (density > 0f) velocityY / density else velocityY
        return when (startAnchor) {
            QueueSettleTarget.Peek -> when {
                velocityDp < -250f || currentHeightPx >= peekHeightPx + resolvedUpThreshold -> QueueSettleTarget.Expanded
                velocityDp > 280f || currentHeightPx <= peekHeightPx - resolvedDismissThreshold -> QueueSettleTarget.Hidden
                else -> QueueSettleTarget.Peek
            }
            QueueSettleTarget.Expanded -> when {
                velocityDp > 280f || currentHeightPx <= expandedHeightPx - resolvedExpandedDownThreshold -> QueueSettleTarget.Peek
                else -> QueueSettleTarget.Expanded
            }
            QueueSettleTarget.Hidden -> when {
                currentHeightPx >= (peekHeightPx + expandedHeightPx) * 0.5f -> QueueSettleTarget.Expanded
                currentHeightPx >= peekHeightPx * 0.45f -> QueueSettleTarget.Peek
                else -> QueueSettleTarget.Hidden
            }
        }
    }

    /**
     * Pre-scroll arbitration inside a locked vertical touch session:
     * - Rule 1: If touch began below Expanded (e.g. STATE_HALF), the sheet claims 100% of upward delta
     *   for the entire touch session, including any excess after hitting expandedHeightPx.
     * - Rule 3 reverse-pull: If started at Expanded and pulled down mid-gesture, pulling back up first
     *   restores the sheet up to expandedHeightPx before the list resumes scrolling.
     */
    fun onPreScrollSession(
        session: QueueVerticalSession,
        deltaY: Float,
        currentHeightPx: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
    ): QueueScrollStepResult {
        if (deltaY < 0f) {
            if (session.startAnchor != QueueSettleTarget.Expanded) {
                val nextH = (currentHeightPx + (-deltaY)).coerceIn(0f, expandedHeightPx)
                return QueueScrollStepResult(nextHeightPx = nextH, consumedY = deltaY)
            }
            if (currentHeightPx < expandedHeightPx - 1f) {
                val room = (expandedHeightPx - currentHeightPx).coerceAtLeast(0f)
                val use = minOf(-deltaY, room)
                val nextH = (currentHeightPx + use).coerceIn(peekHeightPx, expandedHeightPx)
                return QueueScrollStepResult(nextHeightPx = nextH, consumedY = -use)
            }
        }
        return QueueScrollStepResult(nextHeightPx = currentHeightPx, consumedY = 0f)
    }

    /**
     * Post-scroll arbitration once the inner track list hits its backward boundary (index 0, offset 0):
     * - Rule 2: If touch began while scrolled away from Track #1, hitting Track #1 consumes & discards
     *   100% of leftover downward drag/fling while keeping the sheet pinned.
     * - Rule 3: If touch began at Expanded & Track #1, downward drag stops hard at STATE_HALF (peekHeightPx).
     * - Rule 4: If touch began at Peek & Track #1, downward drag collapses smoothly toward Hidden (0f).
     */
    fun onPostScrollSession(
        session: QueueVerticalSession,
        availableY: Float,
        listAtTopNow: Boolean,
        currentHeightPx: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
    ): QueueScrollStepResult {
        if (availableY <= 0f || !listAtTopNow) {
            return QueueScrollStepResult(nextHeightPx = currentHeightPx, consumedY = 0f)
        }
        if (!session.startListAtTop) {
            return QueueScrollStepResult(nextHeightPx = currentHeightPx, consumedY = availableY)
        }
        val minHeightPx = if (session.startAnchor == QueueSettleTarget.Expanded) peekHeightPx else 0f
        val nextH = (currentHeightPx - availableY).coerceIn(minHeightPx, expandedHeightPx)
        return QueueScrollStepResult(nextHeightPx = nextH, consumedY = availableY)
    }

    /**
     * Pre-fling arbitration for a locked vertical touch session.
     * Claims fling velocity whenever the sheet owns the active gesture step so zero momentum
     * leaks into the inner track list.
     */
    fun onPreFlingSession(
        session: QueueVerticalSession,
        availableY: Float,
        currentHeightPx: Float,
        expandedHeightPx: Float,
    ): QueuePostFlingAction = when {
        session.startAnchor != QueueSettleTarget.Expanded && availableY < 0f ->
            QueuePostFlingAction.ConsumeAndSettle
        session.startAnchor == QueueSettleTarget.Expanded && session.startListAtTop && availableY > 0f ->
            QueuePostFlingAction.ConsumeAndSettle
        currentHeightPx < expandedHeightPx - 1f && session.startListAtTop ->
            QueuePostFlingAction.ConsumeAndSettle
        else -> QueuePostFlingAction.None
    }

    /**
     * Post-fling arbitration once the inner list finishes scrolling/flinging.
     * Ensures Rule 2 flings back to Track #1 discard excess momentum cleanly without dropping the sheet.
     */
    fun onPostFlingSession(
        session: QueueVerticalSession,
        availableY: Float,
        listAtTopNow: Boolean,
        currentHeightPx: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
    ): QueuePostFlingAction = when {
        session.startAnchor == QueueSettleTarget.Expanded && !session.startListAtTop ->
            if (availableY > 0f || listAtTopNow) QueuePostFlingAction.ConsumeAndPin else QueuePostFlingAction.None
        currentHeightPx > 1f && currentHeightPx < expandedHeightPx - 1f ->
            QueuePostFlingAction.ConsumeAndSettle
        session.startAnchor == QueueSettleTarget.Expanded && session.startListAtTop && availableY > 0f ->
            QueuePostFlingAction.ConsumeAndSettle
        session.startAnchor == QueueSettleTarget.Peek && session.startListAtTop && availableY > 0f ->
            QueuePostFlingAction.ConsumeAndSettle
        else -> QueuePostFlingAction.None
    }

    /** Returns whichever of the 3 legal stops (`Hidden`, `Peek`, `Expanded`) is closest to [currentHeightPx]. */
    fun nearestThreeStopAnchor(
        currentHeightPx: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
    ): QueueSettleTarget {
        val dHidden = abs(currentHeightPx)
        val dPeek = abs(currentHeightPx - peekHeightPx)
        val dExpanded = abs(currentHeightPx - expandedHeightPx)
        return when {
            dExpanded <= dPeek && dExpanded <= dHidden -> QueueSettleTarget.Expanded
            dPeek <= dHidden -> QueueSettleTarget.Peek
            else -> QueueSettleTarget.Hidden
        }
    }

    /** Interpolates dimmed backdrop scrim: 0.0 -> 0.65 across Hidden..Partial, 0.65 -> 0.80 across Partial..Expanded. */
    fun scrimAlpha(
        heightPx: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
    ): Float {
        if (heightPx <= 0f || peekHeightPx <= 0f) return 0f
        if (heightPx <= peekHeightPx) {
            return ((heightPx / peekHeightPx) * 0.65f).coerceIn(0f, 0.65f)
        }
        val span = (expandedHeightPx - peekHeightPx).coerceAtLeast(1f)
        val extra = ((heightPx - peekHeightPx) / span).coerceIn(0f, 1f) * 0.15f
        return (0.65f + extra).coerceIn(0.65f, 0.80f)
    }

    /** Upward pre-scroll expands the sheet only after the list has reached its end. */
    fun shouldConsumeExpansionScroll(
        deltaY: Float,
        sheetHeightPx: Float,
        expandedHeightPx: Float,
        listCanScrollForward: Boolean,
    ): Boolean = deltaY < 0f &&
        sheetHeightPx < expandedHeightPx - 4f &&
        !listCanScrollForward

    /** Upward flings expand the sheet only after the list has reached its end. */
    fun shouldConsumeExpansionFling(
        availableY: Float,
        sheetHeightPx: Float,
        expandedHeightPx: Float,
        listCanScrollForward: Boolean,
    ): Boolean = availableY < -400f &&
        sheetHeightPx < expandedHeightPx - 4f &&
        !listCanScrollForward

    /** A downward list fling dismisses the sheet only at the very top and near peek. */
    fun shouldDismissOnListFling(
        availableY: Float,
        sheetHeightPx: Float,
        peekHeightPx: Float,
        listCanScrollBackward: Boolean,
    ): Boolean = availableY > 600f &&
        !listCanScrollBackward &&
        sheetHeightPx <= peekHeightPx + 40f

    /**
     * An upward gesture that starts while the sheet is parked at peek expands it first,
     * instead of scrolling the short 40% list window.
     */
    fun shouldExpandOnListScroll(
        deltaY: Float,
        sheetHeightPx: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
    ): Boolean = deltaY < 0f &&
        sheetHeightPx <= peekHeightPx + 4f &&
        sheetHeightPx < expandedHeightPx - 4f

    /** A flick started at peek expands the sheet before the list receives the fling. */
    fun shouldExpandOnListFling(
        availableY: Float,
        sheetHeightPx: Float,
        peekHeightPx: Float,
        expandedHeightPx: Float,
    ): Boolean = availableY < 0f &&
        sheetHeightPx <= peekHeightPx + 4f &&
        sheetHeightPx < expandedHeightPx - 4f

    /** Horizontal swipes only need a small lead over vertical motion, not a perfect axis. */
    fun isHorizontalSwipe(dx: Float, dy: Float, touchSlop: Float): Boolean =
        abs(dx) > touchSlop && abs(dx) >= abs(dy) * AXIS_LIBERAL_RATIO

    /** Vertical scrolls use the same liberal dominance rule, with horizontal checked first. */
    fun isVerticalScroll(dx: Float, dy: Float, touchSlop: Float): Boolean =
        abs(dy) > touchSlop && abs(dy) > abs(dx) * AXIS_LIBERAL_RATIO

    private const val AXIS_LIBERAL_RATIO = 0.75f
}
