// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.core.view.allViews
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.keycustom.BindingCodec
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LetterBindingRefreshInstrumentedTest {
    @Test fun rebindAndRestoreKeepsCapsLockAndNativeListenersOnOtherKeys() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val name = "letter_refresh_${UUID.randomUUID()}"
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(key: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (key == "key_customizations") name else key, mode)
        }
        try {
            instrumentation.runOnMainSync {
                val keyboard = TextKeyboard(context, ThemeManager.activeTheme)
                fun letter(label: String) = keyboard.allViews.filterIsInstance<AltTextKeyView>().first {
                    (it.def as KeyDef.Appearance.AltText).displayText == label
                }
                val key = KeyRef("pinyin_26", "b")
                val actions = mutableListOf<KeyAction>()
                keyboard.keyActionListener = KeyActionListener { action, _ -> actions += action }
                keyboard.onAttach()
                keyboard.caps.performLongClick()
                val b = letter("B")
                val size = b.mainText.textSize
                val nativeName = b.contentDescription
                val nativeImportance = b.importantForAccessibility
                val aListener = letter("A").onGestureListener
                val spaceListener = keyboard.space.onGestureListener
                fun refresh(rules: Map<KeySlot, KeyBinding>) {
                    KeyCustomStore.preferences(context).edit()
                        .putString(KeyBindings.ENTRIES, BindingCodec.encode(rules)).apply()
                    assertTrue(keyboard.refreshLetterBindings(setOf(key)))
                    assertSame(b, letter("B"))
                    assertSame(aListener, letter("A").onGestureListener)
                    assertSame(spaceListener, keyboard.space.onGestureListener)
                    assertEquals("B", b.mainText.text.toString())
                    assertEquals(size, b.mainText.textSize, 0f)
                }
                val tap = KeySlot(key, KeyGesture.TAP)
                refresh(mapOf(tap to KeyBinding.Text("one"),
                    KeySlot(key, KeyGesture.DOUBLE) to KeyBinding.Text("two"),
                    KeySlot(key, KeyGesture.HOLD) to KeyBinding.Symbols(listOf("!", "?"))))
                assertTrue(b.deferClickForDoubleTap)
                b.performClick()
                assertEquals(KeyAction.CommitAction("one"), actions.last())
                refresh(mapOf(tap to KeyBinding.Text("next")))
                assertFalse(b.doubleTapEnabled)
                assertFalse(b.deferClickForDoubleTap)
                assertNull(b.onDoubleTapListener)
                b.performClick()
                assertEquals(KeyAction.CommitAction("next"), actions.last())
                refresh(emptyMap())
                assertNull(b.bindings)
                assertEquals(nativeName, b.contentDescription)
                assertEquals(nativeImportance, b.importantForAccessibility)
                b.performClick()
                assertEquals("B", (actions.last() as KeyAction.FcitxKeyAction).act)
                val panels = mutableListOf<KeyDef.Popup.Keyboard>()
                keyboard.popupActionListener = PopupActionListener { action ->
                    if (action is PopupAction.ShowKeyboardAction) panels += action.keyboard
                }
                b.performLongClick()
                assertEquals("B", panels.single().label)
                assertNull(panels.single().keys)
            }
        } finally {
            target.deleteSharedPreferences(name)
        }
    }
}
