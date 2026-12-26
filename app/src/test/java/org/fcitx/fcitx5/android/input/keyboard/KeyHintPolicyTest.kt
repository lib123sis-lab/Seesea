// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyHintPolicyTest {
    private val b = KeyRef("pinyin_26", "b")
    private val paste = KeyBinding.Tool(KeyCommands.PASTE)
    private val mode = KeyBinding.Tool(KeyCommands.MODE_PREFIX + "pinyin_9")

    @Test fun tapUsesTheSecondarySlotAndHasPriorityOverHold() {
        val rules = mapOf(KeyGesture.TAP to paste, KeyGesture.HOLD to mode)
        assertEquals(KeyHint(icon = R.drawable.ic_baseline_content_paste_24), KeyHintPolicy.hint(b, rules))
        assertEquals(KeyHint(text = "9"), KeyHintPolicy.hint(b, rules - KeyGesture.TAP))
        assertNull(KeyHintPolicy.hint(b, emptyMap()))
    }

    @Test fun noDecorationsForOtherGesturesOrNativeBehavior() {
        assertNull(KeyHintPolicy.hint(b, mapOf(KeyGesture.HOLD to KeyBinding.Off,
            KeyGesture.TAP to KeyBinding.Original(KeyGesture.TAP), KeyGesture.UP to paste,
            KeyGesture.DOUBLE to mode, KeyGesture.taps(4) to paste)))
    }

    @Test fun numberCornerIsReservedEvenForCustomSymbols() {
        val key = KeyRef("pinyin_9", "n2")
        val hold = KeyBinding.Symbols(listOf("👨‍👩‍👧!", "？"))
        assertEquals(KeyHint(text = "👨‍👩‍👧", keepNumber = true),
            KeyHintPolicy.hint(key, mapOf(KeyGesture.HOLD to hold)))
        assertEquals(KeyHint(icon = R.drawable.ic_baseline_content_paste_24, keepNumber = true),
            KeyHintPolicy.hint(key, mapOf(KeyGesture.TAP to paste)))
    }

    @Test fun compactTextNeverChangesTheActualBindingOrBackup() {
        val slot = KeySlot(b, KeyGesture.TAP)
        val original = mapOf(slot to KeyBinding.Text("完整文字保留在设置和备份内"))
        val restored = BindingCodec.decode(BindingCodec.encode(original))
        assertEquals(KeyHint(text = "文"), KeyHintPolicy.hint(b, mapOf(slot.gesture to restored.getValue(slot))))
        assertEquals(original, restored)
        for (text in listOf("好", "🇨🇳", "e\u0301", "👍🏼")) {
            assertEquals(KeyHint(text = text), KeyHintPolicy.hint(b, mapOf(slot.gesture to KeyBinding.Text(text))))
        }
    }

    @Test fun destinationModeCanDisappearAndReturnWithoutASecondPreference() {
        val slot = KeySlot(b, KeyGesture.HOLD)
        val raw = BindingCodec.encode(mapOf(slot to mode))
        val restored = BindingCodec.decode(raw).getValue(slot)
        assertNull(KeyHintPolicy.hint(b, emptyMap()))
        assertEquals(KeyHint(text = "9"), KeyHintPolicy.hint(b, mapOf(slot.gesture to restored)))
        assertEquals("26", KeyCommands.shortLabel(KeyCommands.MODE_PREFIX + "pinyin_26"))
        assertEquals("EN", KeyCommands.shortLabel(KeyCommands.MODE_PREFIX + "english"))
        assertNull(KeyCommands.shortLabel(KeyCommands.PASTE))
    }
}
