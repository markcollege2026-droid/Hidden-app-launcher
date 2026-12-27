package com.hidden.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongPressGestureTest {

    private val slop = 24

    @Test
    fun `long press then move past slop starts drag`() {
        assertTrue(LongPressGesture.shouldStartDrag(true, false, true, 30f, 0f, slop))
        assertTrue(LongPressGesture.shouldStartDrag(true, false, true, 0f, -30f, slop))
        assertTrue(LongPressGesture.shouldStartDrag(true, false, true, 20f, 20f, slop))
    }

    @Test
    fun `small movement while holding does not start drag`() {
        assertFalse(LongPressGesture.shouldStartDrag(true, false, true, 5f, 5f, slop))
        assertFalse(LongPressGesture.shouldStartDrag(true, false, true, 0f, 0f, slop))
    }

    @Test
    fun `no drag without long press or when tile cannot drag`() {
        // Plain swipe/scroll: no long-press yet.
        assertFalse(LongPressGesture.shouldStartDrag(false, false, true, 100f, 0f, slop))
        // Unavailable tile: long-press is release-only (remove dialog).
        assertFalse(LongPressGesture.shouldStartDrag(true, false, false, 100f, 0f, slop))
        // Already dragging: never start twice.
        assertFalse(LongPressGesture.shouldStartDrag(true, true, true, 100f, 0f, slop))
    }

    @Test
    fun `release after long press without drag fires release action`() {
        assertTrue(LongPressGesture.shouldFireRelease(longPressed = true, dragStarted = false))
    }

    @Test
    fun `release after drag or plain tap fires nothing`() {
        assertFalse(LongPressGesture.shouldFireRelease(longPressed = true, dragStarted = true))
        assertFalse(LongPressGesture.shouldFireRelease(longPressed = false, dragStarted = false))
    }
}
