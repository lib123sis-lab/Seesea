// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.junit.Assert.*
import org.junit.Test

class LiftGestureTest {
    @Test fun tapAndShortDragHaveDistinctOutcomes() {
        fun drag(delta: Float, started: Boolean = false, max: Int = ToolbarLayout.liftLimit(false)) =
            LiftGesture.target(60, delta, 9, started, 3f, max)
        assertNull(drag(8f))
        assertEquals(23, drag(9f))
        assertEquals(20, drag(-9f))
        assertEquals(0, drag(-12f))
        assertEquals(21, drag(3f, true))
        assertEquals(48, drag(240f, max = ToolbarLayout.liftLimit(true)))
        assertEquals(80, drag(240f))
    }
}
