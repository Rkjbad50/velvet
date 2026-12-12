package com.velvet.app.unit

import com.velvet.app.ui.OriginTransformCalculator
import com.velvet.app.ui.QueueGesturePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueGesturePolicyTest {

    @Test
    fun swipeActionsRespectThresholdSymmetrically() {
        assertEquals(
            QueueGesturePolicy.SwipeAction.MOVE_TO_TOP,
            QueueGesturePolicy.resolveSwipe(86f, 85f),
        )
        assertEquals(
            QueueGesturePolicy.SwipeAction.REMOVE,
            QueueGesturePolicy.resolveSwipe(-86f, 85f),
        )
        assertEquals(
            QueueGesturePolicy.SwipeAction.SETTLE,
            QueueGesturePolicy.resolveSwipe(84f, 85f),
        )
    }

    @Test
    fun reboundIsOppositeBoundedAndNeverFiresAtRest() {
        assertEquals(0f, QueueGesturePolicy.reboundTargetPx(0f, 85f), 0.0001f)
        assertEquals(-8f, QueueGesturePolicy.reboundTargetPx(120f, 85f), 0.0001f)
        assertEquals(8f, QueueGesturePolicy.reboundTargetPx(-120f, 85f), 0.0001f)
        assertTrue(QueueGesturePolicy.reboundTargetPx(70f, 85f) < 0f)
        assertTrue(kotlin.math.abs(QueueGesturePolicy.reboundTargetPx(70f, 85f)) <= 8f)
    }

    @Test
    fun reboundSpringIsSpringyButNotLoose() {
        val spec = OriginTransformCalculator.queueReboundSpring
        assertTrue("damping=${spec.dampingRatio}", spec.dampingRatio in 0.45f..0.65f)
        assertTrue("stiffness=${spec.stiffness}", spec.stiffness >= 480f)
        assertFalse(spec.dampingRatio >= 0.88f)
    }

    @Test
    fun slotThresholdsAreSymmetricAfterReanchoring() {
        val row = 60f
        val hysteresis = 0.55f

        assertEquals(2, QueueGesturePolicy.nextSlotIndex(32f, 2, row, 6, hysteresis))
        val afterDown = QueueGesturePolicy.nextSlotIndex(34f, 2, row, 6, hysteresis)
        assertEquals(3, afterDown)
        val anchored = QueueGesturePolicy.reanchorAfterSwap(34f, 1, row, hysteresis)
        assertEquals(1f, anchored, 0.001f)

        assertEquals(3, QueueGesturePolicy.nextSlotIndex(anchored, 3, row, 6, hysteresis))
        val afterUp = QueueGesturePolicy.nextSlotIndex(-34f, 3, row, 6, hysteresis)
        assertEquals(2, afterUp)
        assertEquals(-1f, QueueGesturePolicy.reanchorAfterSwap(-34f, -1, row, hysteresis), 0.001f)
    }

    @Test
    fun repeatedSwapsReturnToTheSameSlotWithoutCumulativeBias() {
        val row = 60f
        var index = 2
        var offset = 0f

        fun move(deltaY: Float) {
            offset += deltaY
            val target = QueueGesturePolicy.nextSlotIndex(offset, index, row, 6)
            if (target != index) {
                offset = QueueGesturePolicy.reanchorAfterSwap(offset, target - index, row)
                index = target
            }
        }

        move(34f)
        move(34f)
        assertEquals(4, index)
        move(-36f)
        move(-36f)
        assertEquals(2, index)
        assertTrue("residual=$offset", kotlin.math.abs(offset) < row * 0.55f)
    }

    @Test
    fun visualOffsetIsClampedAndAutoScrollRampsMonotonically() {
        assertEquals(33f, QueueGesturePolicy.draggedVisualOffset(90f, 60f), 0.001f)
        assertEquals(-33f, QueueGesturePolicy.draggedVisualOffset(-90f, 60f), 0.001f)
        assertEquals(0f, QueueGesturePolicy.autoScrollSpeedPx(-4f, 56f), 0.001f)
        assertTrue(
            QueueGesturePolicy.autoScrollSpeedPx(14f, 56f) <
                QueueGesturePolicy.autoScrollSpeedPx(42f, 56f),
        )
        assertEquals(14f, QueueGesturePolicy.autoScrollSpeedPx(80f, 56f), 0.001f)
        assertTrue(
            QueueGesturePolicy.canCommitDrag(
                currentVersion = 9L,
                startVersion = 9L,
                isLocked = false,
                targetIndex = 2,
            ),
        )
        assertFalse(
            QueueGesturePolicy.canCommitDrag(
                currentVersion = 10L,
                startVersion = 9L,
                isLocked = false,
                targetIndex = 2,
            ),
        )
    }

    @Test
    fun continuousDragTrackingMaintainsExactScreenPositionAcrossSwaps() {
        val row = 100f
        var index = 2
        var offsetFromSlot = 0f

        // Drag +56px down -> swaps slot 2 -> 3 and keeps visual screen position at 200 + 56 = 256 (300 - 44)
        val step1 = QueueGesturePolicy.advanceContinuousDrag(
            offsetFromSlotPx = offsetFromSlot + 56f,
            currentIndex = index,
            rowHeightPx = row,
            itemCount = 6,
        )
        index = step1.targetIndex
        offsetFromSlot = step1.offsetFromSlotPx
        assertEquals(3, index)
        assertEquals(-44f, offsetFromSlot, 0.001f)
        assertEquals(256f, index * row + offsetFromSlot, 0.001f)

        // Small jitter up (-3px -> -47px) stays inside 11% hysteresis gap without bouncing back
        val stepJitter = QueueGesturePolicy.advanceContinuousDrag(
            offsetFromSlotPx = offsetFromSlot - 3f,
            currentIndex = index,
            rowHeightPx = row,
            itemCount = 6,
        )
        assertEquals(3, stepJitter.targetIndex)
        assertEquals(-47f, stepJitter.offsetFromSlotPx, 0.001f)

        // Multi-row fast jump up (-170px from slot 3) advances two slots smoothly to slot 1
        val stepMulti = QueueGesturePolicy.advanceContinuousDrag(
            offsetFromSlotPx = stepJitter.offsetFromSlotPx - 120f,
            currentIndex = stepJitter.targetIndex,
            rowHeightPx = row,
            itemCount = 6,
        )
        assertEquals(1, stepMulti.targetIndex)
        assertEquals(33f, stepMulti.offsetFromSlotPx, 0.001f)

        // Edge clamp at index 0 prevents runaway off-list offset
        val stepEdge = QueueGesturePolicy.advanceContinuousDrag(
            offsetFromSlotPx = -280f,
            currentIndex = 1,
            rowHeightPx = row,
            itemCount = 6,
        )
        assertEquals(0, stepEdge.targetIndex)
        assertEquals(-25f, stepEdge.offsetFromSlotPx, 0.001f)
    }

    @Test
    fun velocityAwareSwipeCommitsFastFlicksAndRejectsOpposingVelocity() {
        val threshold = 180f
        val minFlingOffset = 42f

        // Fast right flick after minFlingOffset commits MOVE_TO_TOP
        assertEquals(
            QueueGesturePolicy.SwipeAction.MOVE_TO_TOP,
            QueueGesturePolicy.resolveSwipeWithVelocity(
                offsetPx = 60f,
                velocityPxPerSec = 950f,
                thresholdPx = threshold,
                minFlingOffsetPx = minFlingOffset,
            ),
        )

        // Fast left flick after minFlingOffset commits REMOVE
        assertEquals(
            QueueGesturePolicy.SwipeAction.REMOVE,
            QueueGesturePolicy.resolveSwipeWithVelocity(
                offsetPx = -65f,
                velocityPxPerSec = -900f,
                thresholdPx = threshold,
                minFlingOffsetPx = minFlingOffset,
            ),
        )

        // Tiny distance (18px) even with velocity must NOT accidentally commit
        assertEquals(
            QueueGesturePolicy.SwipeAction.SETTLE,
            QueueGesturePolicy.resolveSwipeWithVelocity(
                offsetPx = 18f,
                velocityPxPerSec = 1400f,
                thresholdPx = threshold,
                minFlingOffsetPx = minFlingOffset,
            ),
        )

        // Positive offset with negative pull-back velocity settles instead of committing
        assertEquals(
            QueueGesturePolicy.SwipeAction.SETTLE,
            QueueGesturePolicy.resolveSwipeWithVelocity(
                offsetPx = 90f,
                velocityPxPerSec = -900f,
                thresholdPx = threshold,
                minFlingOffsetPx = minFlingOffset,
            ),
        )
    }
}
