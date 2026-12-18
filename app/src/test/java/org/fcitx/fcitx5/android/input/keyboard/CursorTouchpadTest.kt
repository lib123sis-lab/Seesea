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
    fun slowDragJumpsFaster() {
        assertEquals(1, CursorTouchpad.charsFor(54f, 18f, slow = true))
    }

    @Test
    fun leftAndRightProduceOppositeSignedOffsets() {
        assertEquals(2, CursorTouchpad.charsFor(36f, 18f, slow = false))
        assertEquals(-2, CursorTouchpad.charsFor(-36f, 18f, slow = false))
        assertEquals(-1, CursorTouchpad.charsFor(-54f, 18f, slow = true))
    }
}
