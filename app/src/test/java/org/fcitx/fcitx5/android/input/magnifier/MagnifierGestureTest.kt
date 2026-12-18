/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.magnifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G38: when the loupe appears and disappears. The tracker is fed numbers, not `MotionEvent`s, so a
 * tap, a fast flick and a slow drag are all one line each here.
 */
class MagnifierGestureTest {
    @Test fun asynchronousRefreshRequiresShowingAcceptedOwnedGesture() {
        val g = gesture()
        g.down(0f, 0f, 0L)
        assertFalse(g.canRefresh(true, true))
        assertTrue(g.move(20f, 0f, 400L))
        assertTrue(g.canRefresh(true, true))
        assertFalse(g.canRefresh(false, true))
        assertFalse(g.canRefresh(true, false))
        g.up()
        assertFalse(g.canRefresh(true, true))
    }

    private val slop = 10f
    private val longPress = 350L

    private fun gesture() = MagnifierGesture(slop, longPress)

    @Test
    fun plainTapNeverShows() {
        val g = gesture()
        g.down(100f, 200f, 0L)
        assertFalse(g.showing)
        assertFalse(g.up())
        assertFalse(g.showing)
    }

    @Test
    fun quickHorizontalFlickMovesCaretWithoutShowing() {
        // Well past the slop, but the press is only 60ms old: a flick, not a loupe.
        val g = gesture()
        g.down(100f, 200f, 0L)
        assertFalse(g.move(400f, 200f, 60L))
        assertFalse(g.showing)
    }

    @Test
    fun longPressThenDragShows() {
        val g = gesture()
        g.down(100f, 200f, 0L)
        // Still inside the slop: holding is not enough by itself.
        assertFalse(g.move(104f, 200f, 500L))
        assertTrue(g.move(160f, 201f, 520L))
        assertTrue(g.showing)
        assertEquals(MagnifierGesture.Phase.SHOWING, g.phase)
    }

    @Test
    fun holdingWithoutDraggingDoesNotShow() {
        val g = gesture()
        g.down(100f, 200f, 0L)
        repeat(10) { i -> assertFalse(g.move(101f, 202f, 100L * (i + 1))) }
        assertFalse(g.showing)
    }

    @Test
    fun verticalDragNeverShows() {
        // Space-bar swipe pages through candidates, not characters; a loupe there would lie.
        val g = gesture()
        g.down(100f, 200f, 0L)
        assertFalse(g.move(140f, 420f, 800L))
        assertFalse(g.showing)
    }

    @Test
    fun followsTheFingerWhileShowing() {
        val g = gesture()
        g.down(100f, 200f, 0L)
        assertTrue(g.move(160f, 200f, 400L))
        assertTrue(g.move(-40f, 260f, 900L))
        assertEquals(-40f, g.pointerX)
        assertEquals(260f, g.pointerY)
    }

    @Test
    fun upReportsWhetherTheLoupeWasShowing() {
        val g = gesture()
        g.down(0f, 0f, 0L)
        g.move(60f, 0f, 400L)
        assertTrue(g.up())
        assertFalse(g.up()) // second UP of the same gesture must not re-hide anything
    }

    @Test
    fun newDownAfterMissingUpStartsOver() {
        val g = gesture()
        g.down(0f, 0f, 0L)
        assertTrue(g.move(60f, 0f, 400L))
        g.down(500f, 500f, 1000L) // a fresh press without a previous UP
        assertFalse(g.showing)
        assertFalse(g.move(620f, 500f, 1100L)) // new press is only 100ms old again
    }

    @Test
    fun pointerStartsAtTheDownPosition() {
        val g = gesture()
        g.down(33f, 44f, 0L)
        assertEquals(33f, g.pointerX)
        assertEquals(44f, g.pointerY)
        assertEquals(MagnifierGesture.Phase.ARMED, g.phase)
    }
}
