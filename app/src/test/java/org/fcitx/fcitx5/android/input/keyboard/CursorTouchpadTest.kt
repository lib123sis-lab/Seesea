/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class CursorTouchpadTest {

    @Test
    fun quickDragMovesOneCharPerStep() {
        assertEquals(0, CursorTouchpad.charsFor(17f, 18f, slow = false))
        assertEquals(3, CursorTouchpad.charsFor(54f, 18f, slow = false))
    }

    @Test
    fun deliberateHoldOnBlankPaddingAllowsFineControl() {
        assertEquals(1, CursorTouchpad.charsFor(54f, 18f, slow = true))
    }

    @Test
    fun firstInterceptedMoveAndFinalSampleAreCountedOnlyOnce() {
        val steps = CursorTouchpad.Steps(CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP)
        steps.start(100f, precision = false)
        assertEquals(1, steps.consume(110f))
        assertEquals(0, steps.consume(110f))
        assertEquals(0, steps.consume(119f))
        assertEquals(2, steps.consume(132f))
        assertEquals(0, steps.consume(132f))
        assertEquals(-1, steps.consume(120f))
    }

    @Test
    fun stationaryFingersNeverMoveCaretBackAndNextDragResetsPace() {
        val steps = CursorTouchpad.Steps(10f)
        steps.start(100f, precision = true)
        assertEquals(-2, steps.consume(49f))
        repeat(100) { assertEquals(0, steps.consume(49f)) }
        steps.start(49f, precision = false)
        assertEquals(-1, steps.consume(39f))
    }

    @Test
    fun leftAndRightProduceOppositeSignedOffsets() {
        assertEquals(2, CursorTouchpad.charsFor(36f, 18f, slow = false))
        assertEquals(-2, CursorTouchpad.charsFor(-36f, 18f, slow = false))
        assertEquals(-1, CursorTouchpad.charsFor(-54f, 18f, slow = true))
    }
}
