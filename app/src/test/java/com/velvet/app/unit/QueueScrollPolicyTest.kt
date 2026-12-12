package com.velvet.app.unit

import com.velvet.app.ui.QueuePostFlingAction
import com.velvet.app.ui.QueueScrollPolicy
import com.velvet.app.ui.QueueSettleTarget
import com.velvet.app.ui.QueueVerticalSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueScrollPolicyTest {

    @Test
    fun upwardScrollIsLeftToListWhileListCanScrollForward() {
        assertFalse(
            QueueScrollPolicy.shouldConsumeExpansionScroll(
                deltaY = -40f,
                sheetHeightPx = 200f,
                expandedHeightPx = 800f,
                listCanScrollForward = true,
            ),
        )
        assertTrue(
            QueueScrollPolicy.shouldConsumeExpansionScroll(
                deltaY = -40f,
                sheetHeightPx = 200f,
                expandedHeightPx = 800f,
                listCanScrollForward = false,
            ),
        )
    }

    @Test
    fun upwardFlingIsLeftToListWhileListCanScrollForward() {
        assertFalse(
            QueueScrollPolicy.shouldConsumeExpansionFling(
                availableY = -600f,
                sheetHeightPx = 200f,
                expandedHeightPx = 800f,
                listCanScrollForward = true,
            ),
        )
        assertTrue(
            QueueScrollPolicy.shouldConsumeExpansionFling(
                availableY = -600f,
                sheetHeightPx = 200f,
                expandedHeightPx = 800f,
                listCanScrollForward = false,
            ),
        )
    }

    @Test
    fun diagonalSwipesAreAllowedWithLiberalAxisDominance() {
        assertTrue(QueueScrollPolicy.isHorizontalSwipe(dx = 12f, dy = 10f, touchSlop = 8f))
        assertTrue(QueueScrollPolicy.isHorizontalSwipe(dx = 30f, dy = 10f, touchSlop = 8f))
        assertTrue(QueueScrollPolicy.isHorizontalSwipe(dx = 31f, dy = 12f, touchSlop = 8f))
        assertTrue(QueueScrollPolicy.isHorizontalSwipe(dx = 30f, dy = 6f, touchSlop = 8f))
        assertFalse(QueueScrollPolicy.isHorizontalSwipe(dx = 10f, dy = 25f, touchSlop = 8f))
        assertTrue(QueueScrollPolicy.isVerticalScroll(dx = 10f, dy = 25f, touchSlop = 8f))
        assertFalse(QueueScrollPolicy.isVerticalScroll(dx = 30f, dy = 10f, touchSlop = 8f))
    }

    @Test
    fun upwardScrollAtPeekExpandsBeforeTheListScrolls() {
        assertTrue(
            QueueScrollPolicy.shouldExpandOnListScroll(
                deltaY = -12f,
                sheetHeightPx = 400f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
        assertTrue(
            QueueScrollPolicy.shouldExpandOnListScroll(
                deltaY = -30f,
                sheetHeightPx = 380f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldExpandOnListScroll(
                deltaY = 12f,
                sheetHeightPx = 400f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldExpandOnListScroll(
                deltaY = -12f,
                sheetHeightPx = 500f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldExpandOnListScroll(
                deltaY = -12f,
                sheetHeightPx = 900f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
    }

    @Test
    fun upwardFlingAtPeekExpandsBeforeTheListFling() {
        assertTrue(
            QueueScrollPolicy.shouldExpandOnListFling(
                availableY = -420f,
                sheetHeightPx = 400f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldExpandOnListFling(
                availableY = 420f,
                sheetHeightPx = 400f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldExpandOnListFling(
                availableY = -420f,
                sheetHeightPx = 620f,
                peekHeightPx = 400f,
                expandedHeightPx = 900f,
            ),
        )
    }

    @Test
    fun expansionFlingThresholdMatchesSettleThreshold() {
        assertTrue(
            QueueScrollPolicy.shouldConsumeExpansionFling(
                availableY = -401f,
                sheetHeightPx = 400f,
                expandedHeightPx = 900f,
                listCanScrollForward = false,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldConsumeExpansionFling(
                availableY = -399f,
                sheetHeightPx = 400f,
                expandedHeightPx = 900f,
                listCanScrollForward = false,
            ),
        )
    }

    @Test
    fun downwardListFlingOnlyDismissesAtTopNearPeek() {
        assertTrue(
            QueueScrollPolicy.shouldDismissOnListFling(
                availableY = 700f,
                sheetHeightPx = 400f,
                peekHeightPx = 400f,
                listCanScrollBackward = false,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldDismissOnListFling(
                availableY = 700f,
                sheetHeightPx = 400f,
                peekHeightPx = 400f,
                listCanScrollBackward = true,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldDismissOnListFling(
                availableY = 700f,
                sheetHeightPx = 620f,
                peekHeightPx = 400f,
                listCanScrollBackward = false,
            ),
        )
        assertFalse(
            QueueScrollPolicy.shouldDismissOnListFling(
                availableY = -700f,
                sheetHeightPx = 400f,
                peekHeightPx = 400f,
                listCanScrollBackward = false,
            ),
        )
    }

    @Test
    fun splitMatchesSheetScrollVectors() {
        val expandedTop = 240f
        val hiddenTop = 2400f

        val n1 = QueueScrollPolicy.split(
            dy = -100f, sheetTop = 1200f, listAtTop = true,
            expandedTop = expandedTop, hiddenTop = hiddenTop,
        )
        assertEquals(100f, n1.sheetDeltaPx, 0f)
        assertEquals(0f, n1.listDeltaPx, 0f)

        val n2 = QueueScrollPolicy.split(
            dy = -300f, sheetTop = 300f, listAtTop = true,
            expandedTop = expandedTop, hiddenTop = hiddenTop,
        )
        assertEquals(60f, n2.sheetDeltaPx, 0f)
        assertEquals(-240f, n2.listDeltaPx, 0f)

        val n3 = QueueScrollPolicy.split(
            dy = 80f, sheetTop = 240f, listAtTop = false,
            expandedTop = expandedTop, hiddenTop = hiddenTop,
        )
        assertEquals(0f, n3.sheetDeltaPx, 0f)
        assertEquals(80f, n3.listDeltaPx, 0f)

        val n4 = QueueScrollPolicy.split(
            dy = 80f, sheetTop = 240f, listAtTop = true,
            expandedTop = expandedTop, hiddenTop = hiddenTop,
        )
        assertEquals(-80f, n4.sheetDeltaPx, 0f)
        assertEquals(0f, n4.listDeltaPx, 0f)

        val n5 = QueueScrollPolicy.split(
            dy = -50f, sheetTop = 240f, listAtTop = true,
            expandedTop = expandedTop, hiddenTop = hiddenTop,
        )
        assertEquals(0f, n5.sheetDeltaPx, 0f)
        assertEquals(-50f, n5.listDeltaPx, 0f)
    }

    @Test
    fun settleMatchesReleaseVectors() {
        val peekTop = 1200f
        val expandedTop = 240f
        val peek = QueueSettleTarget.Peek
        val expanded = QueueSettleTarget.Expanded

        assertEquals(
            expanded,
            QueueScrollPolicy.settle(peek, 1100f, -200f, peekTop, expandedTop),
        )
        assertEquals(
            peek,
            QueueScrollPolicy.settle(peek, 1195f, 0f, peekTop, expandedTop),
        )
        assertEquals(
            QueueSettleTarget.Hidden,
            QueueScrollPolicy.settle(peek, 1500f, 0f, peekTop, expandedTop),
        )
        assertEquals(
            peek,
            QueueScrollPolicy.settle(peek, 1300f, 0f, peekTop, expandedTop),
        )
        assertEquals(
            QueueSettleTarget.Hidden,
            QueueScrollPolicy.settle(peek, 1300f, 1500f, peekTop, expandedTop),
        )
        assertEquals(
            expanded,
            QueueScrollPolicy.settle(expanded, 300f, 0f, peekTop, expandedTop),
        )
        assertEquals(
            peek,
            QueueScrollPolicy.settle(expanded, 600f, 0f, peekTop, expandedTop),
        )
        assertEquals(
            peek,
            QueueScrollPolicy.settle(expanded, 300f, 1500f, peekTop, expandedTop),
        )
        assertEquals(
            QueueSettleTarget.Hidden,
            QueueScrollPolicy.settle(expanded, 300f, 4000f, peekTop, expandedTop),
        )
    }

    @Test
    fun rule1UpwardDragFromHalfConsumesAllDeltaAndFlingEvenPastFull() {
        val peek = 1200f
        val expanded = 2160f
        val session = QueueVerticalSession(
            startAnchor = QueueSettleTarget.Peek,
            startListAtTop = true,
        )

        // First upward drag: partial climb
        val step1 = QueueScrollPolicy.onPreScrollSession(
            session = session,
            deltaY = -400f,
            currentHeightPx = peek,
            peekHeightPx = peek,
            expandedHeightPx = expanded,
        )
        assertEquals(1600f, step1.nextHeightPx, 0.01f)
        assertEquals(-400f, step1.consumedY, 0.01f)

        // Same touch continues upward beyond expanded: consumes 100% so track list sees 0px
        val step2 = QueueScrollPolicy.onPreScrollSession(
            session = session,
            deltaY = -900f,
            currentHeightPx = step1.nextHeightPx,
            peekHeightPx = peek,
            expandedHeightPx = expanded,
        )
        assertEquals(expanded, step2.nextHeightPx, 0.01f)
        assertEquals(-900f, step2.consumedY, 0.01f)

        // Further upward delta after hitting expanded still consumes 100% during Touch #1
        val step3 = QueueScrollPolicy.onPreScrollSession(
            session = session,
            deltaY = -250f,
            currentHeightPx = expanded,
            peekHeightPx = peek,
            expandedHeightPx = expanded,
        )
        assertEquals(expanded, step3.nextHeightPx, 0.01f)
        assertEquals(-250f, step3.consumedY, 0.01f)

        // Upward release fling is claimed 100% by sheet
        assertEquals(
            QueuePostFlingAction.ConsumeAndSettle,
            QueueScrollPolicy.onPreFlingSession(session, availableY = -2800f, currentHeightPx = expanded, expandedHeightPx = expanded),
        )

        // Touch #2 starting in Expanded lets inner track list scroll normally
        val touch2 = QueueVerticalSession(startAnchor = QueueSettleTarget.Expanded, startListAtTop = true)
        val touch2Step = QueueScrollPolicy.onPreScrollSession(touch2, -250f, expanded, peek, expanded)
        assertEquals(0f, touch2Step.consumedY, 0.01f)
    }

    @Test
    fun rule2ScrolledListAtFullPinsSheetAtFullWhenHittingTrack1() {
        val peek = 1200f
        val expanded = 2160f
        val session = QueueVerticalSession(
            startAnchor = QueueSettleTarget.Expanded,
            startListAtTop = false,
        )

        // List still scrolling backward -> not at top yet
        val beforeTop = QueueScrollPolicy.onPostScrollSession(session, availableY = 200f, listAtTopNow = false, expanded, peek, expanded)
        assertEquals(0f, beforeTop.consumedY, 0.01f)
        assertEquals(expanded, beforeTop.nextHeightPx, 0.01f)

        // Hits Track #1 mid-drag or mid-fling: consumes & discards excess downward delta without dropping sheet
        val atTopOvershoot = QueueScrollPolicy.onPostScrollSession(session, availableY = 450f, listAtTopNow = true, expanded, peek, expanded)
        assertEquals(450f, atTopOvershoot.consumedY, 0.01f)
        assertEquals(expanded, atTopOvershoot.nextHeightPx, 0.01f)

        assertEquals(
            QueuePostFlingAction.ConsumeAndPin,
            QueueScrollPolicy.onPostFlingSession(session, availableY = 1800f, listAtTopNow = true, currentHeightPx = expanded, peekHeightPx = peek, expandedHeightPx = expanded),
        )
    }

    @Test
    fun rule3FullToHalfHardFloorClampsAtPeekAndRule4HalfToClosedCollapses() {
        val peek = 1200f
        val expanded = 2160f
        val fullSession = QueueVerticalSession(startAnchor = QueueSettleTarget.Expanded, startListAtTop = true)

        // Huge downward drag from Expanded stops cleanly at Peek floor clamp while consuming 100%
        val fullDrop = QueueScrollPolicy.onPostScrollSession(fullSession, availableY = 2000f, listAtTopNow = true, expanded, peek, expanded)
        assertEquals(peek, fullDrop.nextHeightPx, 0.01f)
        assertEquals(2000f, fullDrop.consumedY, 0.01f)
        assertEquals(
            QueuePostFlingAction.ConsumeAndSettle,
            QueueScrollPolicy.onPreFlingSession(fullSession, availableY = 4000f, currentHeightPx = peek, expandedHeightPx = expanded),
        )

        // Reverse pull upward before lifting recovers back toward Expanded without scrolling track list
        val recoverUp = QueueScrollPolicy.onPreScrollSession(fullSession, deltaY = -200f, currentHeightPx = expanded - 300f, peek, expanded)
        assertEquals(expanded - 100f, recoverUp.nextHeightPx, 0.01f)
        assertEquals(-200f, recoverUp.consumedY, 0.01f)

        // Next gesture starting at Peek (Rule 4) collapses below Peek toward 0f
        val peekSession = QueueVerticalSession(startAnchor = QueueSettleTarget.Peek, startListAtTop = true)
        val closeDrop = QueueScrollPolicy.onPostScrollSession(peekSession, availableY = 500f, listAtTopNow = true, peek, peek, expanded)
        assertEquals(peek - 500f, closeDrop.nextHeightPx, 0.01f)
        assertEquals(500f, closeDrop.consumedY, 0.01f)
    }
}
