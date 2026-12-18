// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Rect
import androidx.core.view.allViews
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpec
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.PopupKeyboardUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class TextKeyboardPopupInstrumentedTest {
    @Test fun customLetterLongPressCanSelectBothLiteralValues() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val testPrefs = "key_custom_popup_test_${UUID.randomUUID()}"
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == "key_customizations") testPrefs else name, mode)
        }

        try {
            KeyCustomStore.save(context, listOf(KeyCustomSpec("a", listOf("hhhh", "ffff"))))
            var nativePopup: PopupAction.ShowKeyboardAction? = null
            var customKeys: List<String>? = null
            val choices = mutableListOf<KeyAction?>()

            instrumentation.runOnMainSync {
                val theme = ThemeManager.activeTheme
                val keyboard = TextKeyboard(context, theme)
                fun longPress(letter: String): PopupAction.ShowKeyboardAction? {
                    var forwarded: PopupAction.ShowKeyboardAction? = null
                    keyboard.popupActionListener = PopupActionListener { action ->
                        if (action is PopupAction.ShowKeyboardAction) forwarded = action
                    }
                    keyboard.allViews.filterIsInstance<TextKeyView>().first {
                        (it.def as KeyDef.Appearance.Text).displayText == letter
                    }.performLongClick()
                    return forwarded
                }

                nativePopup = longPress("B")
                val keys = longPress("A")?.keyboard?.keys ?: return@runOnMainSync
                customKeys = keys.toList()
                val panel = PopupKeyboardUi(
                    context, theme, Rect(0, 0, 360, 240), Rect(150, 160, 188, 208), {},
                    12f, 38, 48, 116, keys, keys, literalCommit = true
                )
                for (column in 0 until 2) {
                    panel.changeFocus(panel.offsetX + column * 38f + 19f, panel.offsetY + 24f)
                    choices += panel.onTrigger()
                }
            }

            assertEquals("b", nativePopup?.keyboard?.label)
            assertNull(nativePopup?.keyboard?.keys)
            assertEquals(listOf("hhhh", "ffff"), customKeys)
            assertEquals(setOf(KeyAction.CommitAction("hhhh"), KeyAction.CommitAction("ffff")), choices.toSet())
        } finally {
            target.deleteSharedPreferences(testPrefs)
        }
    }
}
