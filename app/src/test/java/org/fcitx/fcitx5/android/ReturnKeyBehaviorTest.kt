// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.ReturnKey
import org.junit.Assert.*
import org.junit.Test

class ReturnKeyBehaviorTest {
    @Test fun returnPressAndLongPressHaveSeparateActions() {
        val key = ReturnKey()
        assertTrue(key.behaviors.filterIsInstance<KeyDef.Behavior.Press>().single().action is KeyAction.SymAction)
        assertEquals(KeyAction.SendAction, key.behaviors.filterIsInstance<KeyDef.Behavior.LongPress>().single().action)
        assertNull(key.popup)
    }
}
