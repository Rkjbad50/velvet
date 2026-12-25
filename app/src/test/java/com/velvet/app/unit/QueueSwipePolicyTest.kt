package com.velvet.app.unit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.velvet.app.ui.QueueSwipePolicy
import com.velvet.app.ui.createM3ExpressiveLightColors
import com.velvet.app.ui.createM3ExpressiveDarkColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueSwipePolicyTest {

    @Test
    fun leftRemoveThresholdUsesThirtyEightPercentWhenRowIsWideEnough() {
        assertEquals(380f, QueueSwipePolicy.leftRemoveThresholdPx(rowWidthPx = 1000f, minThresholdPx = 85f), 0.001f)
    }

    @Test
    fun rightAddThresholdUsesThirtyThreePercentWhenRowIsWideEnough() {
        assertEquals(330f, QueueSwipePolicy.rightAddThresholdPx(rowWidthPx = 1000f, minThresholdPx = 85f), 0.001f)
    }

    @Test
    fun thresholdsNeverDropBelowTheLegacyMinimum() {
        assertEquals(85f, QueueSwipePolicy.leftRemoveThresholdPx(rowWidthPx = 200f, minThresholdPx = 85f), 0.001f)
        assertEquals(85f, QueueSwipePolicy.rightAddThresholdPx(rowWidthPx = 200f, minThresholdPx = 85f), 0.001f)
        assertEquals(85f, QueueSwipePolicy.leftRemoveThresholdPx(rowWidthPx = 0f, minThresholdPx = 85f), 0.001f)
        assertEquals(85f, QueueSwipePolicy.rightAddThresholdPx(rowWidthPx = 0f, minThresholdPx = 85f), 0.001f)
    }

    @Test
    fun axisLockPrefersHorizontalWhenDxDominates() {
        assertEquals(QueueSwipePolicy.AxisLock.HORIZONTAL, QueueSwipePolicy.lockAxis(dx = 30f, dy = 10f, touchSlop = 8f))
        assertEquals(QueueSwipePolicy.AxisLock.HORIZONTAL, QueueSwipePolicy.lockAxis(dx = 31f, dy = 24f, touchSlop = 8f))
    }

    @Test
    fun axisLockPrefersVerticalWhenDyDominates() {
        assertEquals(QueueSwipePolicy.AxisLock.VERTICAL, QueueSwipePolicy.lockAxis(dx = 10f, dy = 30f, touchSlop = 8f))
        assertEquals(QueueSwipePolicy.AxisLock.VERTICAL, QueueSwipePolicy.lockAxis(dx = 24f, dy = 31f, touchSlop = 8f))
    }

    @Test
    fun axisLockRemainsUndecidedBelowSlop() {
        assertEquals(QueueSwipePolicy.AxisLock.UNDECIDED, QueueSwipePolicy.lockAxis(dx = 3f, dy = 5f, touchSlop = 8f))
        assertEquals(QueueSwipePolicy.AxisLock.UNDECIDED, QueueSwipePolicy.lockAxis(dx = 0f, dy = 0f, touchSlop = 8f))
    }

    @Test
    fun underlayAlphaIsZeroAtRestAndClampedAtTheThreshold() {
        val threshold = 200f

        assertEquals(0f, QueueSwipePolicy.addAlpha(0f, threshold), 0.001f)
        assertEquals(0f, QueueSwipePolicy.removeAlpha(0f, threshold), 0.001f)

        assertEquals(0.5f, QueueSwipePolicy.addAlpha(100f, threshold), 0.001f)
        assertEquals(0f, QueueSwipePolicy.removeAlpha(100f, threshold), 0.001f)

        assertEquals(1f, QueueSwipePolicy.addAlpha(threshold, threshold), 0.001f)
        assertEquals(0f, QueueSwipePolicy.removeAlpha(threshold, threshold), 0.001f)

        assertEquals(1f, QueueSwipePolicy.addAlpha(400f, threshold), 0.001f)
        assertEquals(0f, QueueSwipePolicy.removeAlpha(400f, threshold), 0.001f)
    }

    @Test
    fun leftSwipeOnlyFadesTheRemoveUnderlay() {
        val threshold = 200f

        assertEquals(0f, QueueSwipePolicy.addAlpha(-100f, threshold), 0.001f)
        assertEquals(0.5f, QueueSwipePolicy.removeAlpha(-100f, threshold), 0.001f)
        assertEquals(0f, QueueSwipePolicy.addAlpha(-threshold, threshold), 0.001f)
        assertEquals(1f, QueueSwipePolicy.removeAlpha(-threshold, threshold), 0.001f)
        assertEquals(0f, QueueSwipePolicy.addAlpha(-400f, threshold), 0.001f)
        assertEquals(1f, QueueSwipePolicy.removeAlpha(-400f, threshold), 0.001f)
    }

    @Test
    fun underlaysAreNotComposedForASettledRow() {
        assertFalse(QueueSwipePolicy.shouldShowUnderlay(0f))
        assertFalse(QueueSwipePolicy.shouldShowUnderlay(0.4f))
        assertTrue(QueueSwipePolicy.shouldShowUnderlay(1f))
        assertTrue(QueueSwipePolicy.shouldShowUnderlay(-12f))
    }

    @Test
    fun swipeAddIsAThemeTokenWithDarkAndLightVariants() {
        val light = createM3ExpressiveLightColors(Color(0xFF9333EA))
        val dark = createM3ExpressiveDarkColors(Color(0xFF9333EA))

        assertEquals(Color(0xFF2E7D32), light.swipeAdd)
        assertEquals(Color(0xFF22C55E), dark.swipeAdd)
        assertNotEquals(light.swipeAdd, dark.swipeAdd)
        assertTrue("white icon must contrast with light swipe green", light.swipeAdd.luminance() < 0.5f)
        assertTrue("white icon must contrast with dark swipe green", dark.swipeAdd.luminance() < 0.5f)
    }
}
