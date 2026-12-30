// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.broadcast

import org.junit.Assert.*
import org.junit.Test

class PreeditPresenceTest {
    @Test fun eitherHalfMayLeadAndClearingTheOtherDoesNotFlicker() {
        for (clientFirst in listOf(true, false)) {
            val state = PreeditPresence()
            fun first(has: Boolean) = if (clientFirst) state.update(has, null) else state.update(null, has)
            fun second(has: Boolean) = if (clientFirst) state.update(null, has) else state.update(has, null)
            repeat(500) {
                assertTrue(first(true))
                assertFalse(second(false))
                assertFalse(second(true))
                assertFalse(first(false))
                assertFalse(state.empty)
                assertTrue(second(false))
                assertTrue(state.empty)
            }
        }
    }

    @Test fun newEditorDropsBothSourcesAndResyncPublishesAtMostOnce() {
        val state = PreeditPresence()
        assertTrue(state.update(true, true))
        assertTrue(state.update(false, false))
        assertFalse(state.update(null, false))
        assertTrue(state.update(false, true))
        assertFalse(state.update(true, false))
        assertTrue(state.update(false, null))
        assertTrue(state.empty)
    }
}
