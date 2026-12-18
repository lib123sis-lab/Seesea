/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the 「输入法」popup's layout row. No View / dialog / prefs object is involved:
 * [KeyboardLayoutSwitch] only maps the persisted flag to the checked option and orders the two
 * side effects (write pref, then switch the active layout).
 */
class KeyboardLayoutSwitchTest {

    @Test
    fun currentNineKeyFalseChecksThe26KeyOption() {
        assertEquals(KeyboardLayoutChoice.KEY_26, KeyboardLayoutSwitch.current(false))
        assertEquals(0, KeyboardLayoutSwitch.current(false).ordinal)
    }

    @Test
    fun currentNineKeyTrueChecksTheNineKeyOption() {
        assertEquals(KeyboardLayoutChoice.KEY_9, KeyboardLayoutSwitch.current(true))
        assertEquals(1, KeyboardLayoutSwitch.current(true).ordinal)
    }

    @Test
    fun optionIndexMapsToTheLayoutAndRejectsOtherRows() {
        assertEquals(KeyboardLayoutChoice.KEY_26, KeyboardLayoutChoice.fromOptionIndex(0))
        assertEquals(KeyboardLayoutChoice.KEY_9, KeyboardLayoutChoice.fromOptionIndex(1))
        assertNull(KeyboardLayoutChoice.fromOptionIndex(2))
        assertNull(KeyboardLayoutChoice.fromOptionIndex(-1))
    }

    @Test
    fun selectingTheActiveLayoutIsANoOp() {
        assertTrue(KeyboardLayoutSwitch.isNoOp(currentNineKey = false, KeyboardLayoutChoice.KEY_26))
        assertTrue(KeyboardLayoutSwitch.isNoOp(currentNineKey = true, KeyboardLayoutChoice.KEY_9))
        assertFalse(KeyboardLayoutSwitch.isNoOp(currentNineKey = false, KeyboardLayoutChoice.KEY_9))
        assertFalse(KeyboardLayoutSwitch.isNoOp(currentNineKey = true, KeyboardLayoutChoice.KEY_26))
    }

    @Test
    fun applyingWritesThePreferenceBeforeSwitchingTheLayout() {
        val order = ArrayList<String>()
        KeyboardLayoutSwitch.apply(
            KeyboardLayoutChoice.KEY_9,
            writePreference = { nineKey -> order.add("write:$nineKey") },
            switchLayout = { order.add("switch") },
        )
        // A session change during the switch must not resurrect the old layout, so the pref has
        // to be persisted first.
        assertEquals(listOf("write:true", "switch"), order)
    }

    @Test
    fun applyingThe26KeyLayoutWritesFalse() {
        var written: Boolean? = null
        var switched = false
        KeyboardLayoutSwitch.apply(
            KeyboardLayoutChoice.KEY_26,
            writePreference = { written = it },
            switchLayout = { switched = true },
        )
        assertEquals(false, written)
        assertTrue(switched)
    }
}
