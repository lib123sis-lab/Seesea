package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.*
import org.junit.Test

class KeyboardHandwritingGateTest {
    private val connection = Any()
    private fun state() = KeyboardHandwritingGate.State(
        session = 9, edit = 17, connection = connection, toolRevision = 4,
        visible = true, keyboard = true, password = false, preedit = false, toolEnabled = true,
    )

    @Test fun entryRequiresLiveNonPasswordKeyboardWithoutComposition() {
        val good = state()
        assertTrue(KeyboardHandwritingGate.canOpen(good))
        assertFalse(KeyboardHandwritingGate.canOpen(good.copy(password = true)))
        assertFalse(KeyboardHandwritingGate.canOpen(good.copy(preedit = true)))
        assertFalse(KeyboardHandwritingGate.canOpen(good.copy(visible = false)))
        assertFalse(KeyboardHandwritingGate.canOpen(good.copy(keyboard = false)))
        assertFalse(KeyboardHandwritingGate.canOpen(good.copy(toolEnabled = false)))
        assertFalse(KeyboardHandwritingGate.canOpen(good.copy(connection = null)))
    }

    @Test fun resultsAndClicksRequireSameEditorCursorToolAndInk() {
        val good = state()
        val stamp = KeyboardHandwritingGate.Stamp(good, inkRevision = 12)
        assertTrue(KeyboardHandwritingGate.isCurrent(stamp, good, 12))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good, 13))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good.copy(session = 10), 12))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good.copy(edit = 18), 12))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good.copy(connection = Any()), 12))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good.copy(toolRevision = 5), 12))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good.copy(preedit = true), 12))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good.copy(password = true), 12))
        assertFalse(KeyboardHandwritingGate.isCurrent(stamp, good.copy(visible = false), 12))
    }
}
