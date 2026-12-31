// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.junit.Assert.*
import org.junit.Test

class KeyboardLayoutsTest {
    @Test fun coldFrameWithoutAnEnglishSelectionMustNotBorrowTheOldUsEngine() {
        for (mode in listOf(null, KeyboardMode.Xiaohe, KeyboardMode.Microsoft)) {
            val expected = mode ?: KeyboardMode.Pinyin26
            assertEquals(expected, KeyboardLayouts.textMode(false, false, "keyboard-us", null, mode))
        }
    }

    @Test fun coldSecureFrameUsesPlainLatinKeysWithoutSelectingEnglish() {
        assertEquals(KeyboardMode.Pinyin26, KeyboardLayouts.textMode(true, false, "keyboard-us", KeyboardMode.Korean, null))
    }

    @Test fun textModesDistinguishStaleEngineAndSensitiveEditors() {
        val choices = KeyboardMode.entries + listOf(null)
        for (direct in choices) for (phonetic in choices) {
            fun select(sensitive: Boolean, pending: Boolean, ime: String?) =
                KeyboardLayouts.textMode(sensitive, pending, ime, direct, phonetic, englishEnabled = true)
            val primary = phonetic?.takeIf { it.profile != null } ?: KeyboardMode.Pinyin26
            val local = direct?.takeIf { it.direct } ?: KeyboardMode.English
            assertEquals(KeyboardMode.English, select(true, true, "keyboard-us"))
            assertEquals(KeyboardMode.English, select(true, false, "pinyin"))
            assertEquals(local, select(false, false, "keyboard-us"))
            assertEquals(primary, select(false, true, "keyboard-us"))
            assertEquals(primary, select(false, false, null))
            assertEquals(primary, select(false, false, "pinyin"))
        }
    }

    @Test fun refreshingAndResolvingLayoutsNeverConstructsDetachedViews() {
        val layouts = KeyboardLayouts({ error("inflated view") }, { error("loaded theme") }, { false })
        val modes = KeyboardMode.entries.filter { it != KeyboardMode.Pinyin9 && it != KeyboardMode.Handwriting }
        val text = modes.map { mode ->
            val layout = requireNotNull(layouts.find(TextKeyboard.Name, mode))
            assertSame(layout, layouts.find(TextKeyboard.Name, mode))
            assertEquals(mode.takeIf { it.direct }, layout.language)
            layout
        }
        assertEquals(modes.size, text.distinct().size)
        for (name in listOf(NineKeySentenceKeyboard.Name, NumberKeyboard.Name)) {
            val layout = requireNotNull(layouts.find(name, KeyboardMode.Pinyin26))
            assertSame(layout, layouts.find(name, KeyboardMode.English))
            assertFalse(layout.view.isInitialized())
        }
        assertNull(layouts.find("Symbol", KeyboardMode.English))
        assertTrue(layouts.refreshLetterBindings(setOf(KeyRef("pinyin_26", "j"))))
        layouts.resetAfterEditorCommand()
        assertTrue(text.none { it.view.isInitialized() })
    }
}
