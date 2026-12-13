package com.velvet.app.unit

import com.velvet.app.ui.QueueScrollPolicy
import com.velvet.app.ui.QueueSettleTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueThreeStopAnchorTest {
    private val peek = 1200f
    private val expanded = 2160f // ~90%; hidden=0f; sheet only settles to Hidden, Peek, or Expanded
    private val peekHeight = peek
    private val expandedHeight = expanded

    private fun settle(start: QueueSettleTarget, h: Float, v: Float = 0f, density: Float = 1f) =
        QueueScrollPolicy.resolveThreeStopAnchor(start, h, v, peekHeight, expandedHeight, density = density)

    @Test fun `only hidden peek expanded single step stops`() {
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Peek, peek))
        assertEquals(QueueSettleTarget.Expanded, settle(QueueSettleTarget.Peek, peek, -500f))
        assertEquals(QueueSettleTarget.Hidden, settle(QueueSettleTarget.Peek, peek, 5000f))
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Expanded, expanded, 400f))
        assertEquals(QueueSettleTarget.Expanded, settle(QueueSettleTarget.Expanded, expanded))
        // Rule 3: Even high velocity downward swipe from Expanded stops at Peek (never skips to Hidden)
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Expanded, expanded, 3000f))
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Expanded, expanded, 10000f))
        assertEquals(QueueSettleTarget.Hidden, settle(QueueSettleTarget.Hidden, 0f))
    }

    @Test fun `velocity independent gentle drags trigger single step and tiny tremor rebounds`() {
        // Micro-jitter (< 24dp) at zero velocity rebounds cleanly to start anchor
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Peek, peek + 15f))
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Peek, peek - 15f))
        assertEquals(QueueSettleTarget.Expanded, settle(QueueSettleTarget.Expanded, expanded - 15f))

        // Gentle normal drag (>= 24dp..32dp) with zero velocity transitions cleanly 1 step
        assertEquals(QueueSettleTarget.Expanded, settle(QueueSettleTarget.Peek, peek + 25f, v = 0f))
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Expanded, expanded - 25f, v = 0f))
        assertEquals(QueueSettleTarget.Hidden, settle(QueueSettleTarget.Peek, peek - 30f, v = 0f))

        // Density-scaled gentle drag (density = 3.0 -> 26dp = 78px) with zero velocity
        assertEquals(QueueSettleTarget.Expanded, settle(QueueSettleTarget.Peek, peek + 78f, v = 0f, density = 3f))
        assertEquals(QueueSettleTarget.Peek, settle(QueueSettleTarget.Expanded, expanded - 78f, v = 0f, density = 3f))
        assertEquals(QueueSettleTarget.Hidden, settle(QueueSettleTarget.Peek, peek - 90f, v = 0f, density = 3f))

        assertEquals(QueueSettleTarget.Expanded, settle(QueueSettleTarget.Hidden, (peek + expanded) / 2f + 1f))
    }

    @Test fun `initial invoke peek first upward expands`() {
        assertEquals(QueueSettleTarget.Expanded, settle(QueueSettleTarget.Peek, peek, -400f))
    }

    @Test fun `nearestThreeStopAnchor snaps to the closest legal stop`() {
        assertEquals(QueueSettleTarget.Hidden, QueueScrollPolicy.nearestThreeStopAnchor(0f, peek, expanded))
        assertEquals(QueueSettleTarget.Hidden, QueueScrollPolicy.nearestThreeStopAnchor(100f, peek, expanded))
        assertEquals(QueueSettleTarget.Peek, QueueScrollPolicy.nearestThreeStopAnchor(peek, peek, expanded))
        assertEquals(QueueSettleTarget.Peek, QueueScrollPolicy.nearestThreeStopAnchor(peek - 10f, peek, expanded))
        assertEquals(QueueSettleTarget.Expanded, QueueScrollPolicy.nearestThreeStopAnchor(expanded, peek, expanded))
        assertEquals(QueueSettleTarget.Expanded, QueueScrollPolicy.nearestThreeStopAnchor(expanded - 10f, peek, expanded))
        assertEquals(QueueSettleTarget.Peek, QueueScrollPolicy.nearestThreeStopAnchor((peek + expanded) / 2f - 1f, peek, expanded))
        assertEquals(QueueSettleTarget.Expanded, QueueScrollPolicy.nearestThreeStopAnchor((peek + expanded) / 2f + 1f, peek, expanded))
    }
}
