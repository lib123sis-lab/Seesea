// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactKeyboardSessionTest {
    private val session = CompactKeyboardSession()

    @Test fun constrainedPhoneAndTabletWindowsRequireValidCurrentAndMaximumBounds() {
        assertTrue(FloatingAutoWindow.constrained(620, 2300, 1080, 2400))
        assertTrue(FloatingAutoWindow.constrained(1750, 930, 1800, 1440))
        assertFalse(FloatingAutoWindow.constrained(1080, 2400, 1080, 2400))
        assertFalse(FloatingAutoWindow.constrained(1080, 2220, 1080, 2400))
        assertFalse(FloatingAutoWindow.constrained(800, 1600, 1000, 2000))
        assertFalse(FloatingAutoWindow.constrained(2400, 1080, 1080, 2400))
        assertFalse(FloatingAutoWindow.constrained(0, 1, 1000, 2000))
        assertFalse(FloatingAutoWindow.constrained(300, 700, 0, 0))
        assertFalse(FloatingAutoWindow.legacyTabletWindow(250, 390))
        assertFalse(FloatingAutoWindow.legacyTabletWindow(0, 800))
        assertTrue(FloatingAutoWindow.legacyTabletWindow(380, 800))
    }

    @Test fun enteringAndLeavingAWindowChangesOnlyTheActiveLayout() {
        session.start("notes", false, Mode.ONE_HAND, autoFloat = false)
        assertEquals(Mode.ONE_HAND, session.mode)
        session.start("notes", true, Mode.ONE_HAND, autoFloat = true)
        assertEquals(Mode.FLOATING, session.mode)
        assertTrue(session.selectForEditor(Mode.HANDED))
        session.start("notes", true, Mode.ONE_HAND, autoFloat = true)
        assertEquals(Mode.HANDED, session.mode)
        session.start("notes", true, Mode.ONE_HAND, autoFloat = false)
        assertEquals(Mode.ONE_HAND, session.mode)
        session.start("notes", true, Mode.ONE_HAND, autoFloat = true)
        assertEquals(Mode.FLOATING, session.mode)
    }

    @Test fun leavingListedHostRestoresSelectedShapeEvenWhenEditorRestarts() {
        for (mode in Mode.entries) {
            session.start("game", false, mode, autoFloat = true)
            assertEquals(Mode.FLOATING, session.mode)
            session.start("notes", true, mode, autoFloat = false)
            assertEquals(mode, session.mode)
        }
    }

    @Test fun sameSelectionAndTemporaryFullWidthWinOnlyForCurrentEditor() {
        for (selected in Mode.entries) {
            session.start("game", false, selected, autoFloat = true)
            session.preferencesChanged(selected, membershipChanged = false, autoFloat = true)
            assertEquals(selected, session.mode)
            session.start("game", true, selected, autoFloat = true)
            assertEquals(selected, session.mode)
            session.start("game", false, selected, autoFloat = true)
            assertEquals(Mode.FLOATING, session.mode)
            assertTrue(session.selectForEditor(Mode.FULL))
            assertEquals(Mode.FULL, session.mode)
            session.finish(selected)
            assertNull(session.host)
            assertEquals(selected, session.mode)
            session.start("game", true, selected, autoFloat = true)
            assertEquals(Mode.FLOATING, session.mode)
        }
    }

    @Test fun appListChangesImmediatelyReevaluateTheCurrentEditor() {
        session.start("notes", false, Mode.HANDED, autoFloat = false)
        session.preferencesChanged(Mode.HANDED, membershipChanged = true, autoFloat = true)
        assertEquals(Mode.FLOATING, session.mode)
        session.preferencesChanged(Mode.ONE_HAND, membershipChanged = false, autoFloat = true)
        assertEquals(Mode.ONE_HAND, session.mode)
        session.preferencesChanged(Mode.ONE_HAND, membershipChanged = true, autoFloat = false)
        assertEquals(Mode.ONE_HAND, session.mode)
        session.preferencesChanged(Mode.ONE_HAND, membershipChanged = true, autoFloat = true)
        assertEquals(Mode.FLOATING, session.mode)
        session.preferencesChanged(Mode.ONE_HAND, membershipChanged = true, autoFloat = false)
        assertEquals(Mode.ONE_HAND, session.mode)
    }

    @Test fun tabletWindowStillFloatsWithoutAnAppListAndHonoursRestore() {
        session.start(null, false, Mode.ONE_HAND, autoFloat = true)
        assertEquals(Mode.FLOATING, session.mode)
        assertTrue(session.selectForEditor(Mode.FULL))
        session.start(null, true, Mode.ONE_HAND, autoFloat = true)
        assertEquals(Mode.FULL, session.mode)
        session.start(null, false, Mode.ONE_HAND, autoFloat = true)
        assertEquals(Mode.FLOATING, session.mode)
        session.start(null, false, Mode.FLOATING, autoFloat = false)
        assertFalse(session.selectForEditor(Mode.FULL))
    }

    @Test fun toolbarSelectionInOneListedAppDoesNotChangeTheNextAppOrGlobalChoice() {
        for (mode in Mode.entries) {
            session.start("game.a", false, Mode.HANDED, autoFloat = true)
            assertTrue(session.selectForEditor(mode))
            assertEquals(mode, session.mode)
            session.start("game.b", true, Mode.HANDED, autoFloat = true)
            assertEquals(Mode.FLOATING, session.mode)
            session.start("notes", false, Mode.HANDED, autoFloat = false)
            assertEquals(Mode.HANDED, session.mode)
            assertFalse(session.selectForEditor(mode))
        }
    }
}
