// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PinnedOrderTest {
    @Test fun partialPageDragPreservesConcurrentCopiesAndUnseenPins() {
        assertEquals(listOf(9, 3, 8, 1, 2, 7), PinnedOrder.merge(listOf(9, 1, 8, 2, 3, 7), listOf(3, 1, 2)))
    }

    @Test fun pinnedRowsRemovedDuringDragCannotBeResurrected() {
        val current = listOf(1, 2)
        assertNull(PinnedOrder.merge(current, listOf(3, 2, 1)))
        assertNull(PinnedOrder.merge(current, listOf(1, 1)))
        assertNull(PinnedOrder.merge(current, current))
    }
}
