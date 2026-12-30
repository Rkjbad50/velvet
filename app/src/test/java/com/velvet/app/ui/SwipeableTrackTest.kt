package com.velvet.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeableTrackTest {

    @Test
    fun `drag past threshold triggers right queue or left like`() {
        assertEquals(SwipeAction.QUEUE, resolveSwipeAction(72f, 72f, 48f, 0f))
        assertEquals(SwipeAction.LIKE_OR_PLAYLIST, resolveSwipeAction(-72f, 72f, 48f, 0f))
    }

    @Test
    fun `dragging back before release cancels action`() {
        assertEquals(SwipeAction.NONE, resolveSwipeAction(20f, 72f, 48f, 0f))
        assertEquals(SwipeAction.NONE, resolveSwipeAction(-30f, 72f, 48f, 0f))
    }

    @Test
    fun `fast flick past 48dp triggers action`() {
        assertEquals(SwipeAction.QUEUE, resolveSwipeAction(50f, 72f, 48f, 1200f))
        assertEquals(SwipeAction.LIKE_OR_PLAYLIST, resolveSwipeAction(-50f, 72f, 48f, -1200f))
        assertEquals(SwipeAction.NONE, resolveSwipeAction(30f, 72f, 48f, 1200f))
        assertEquals(SwipeAction.NONE, resolveSwipeAction(50f, 72f, 48f, 400f))
    }
}
