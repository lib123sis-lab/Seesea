// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.picker

import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.EmojiSkinTone
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.TextKeyView
import org.fcitx.fcitx5.android.input.popup.EmojiModifier
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.junit.Assert.*
import androidx.test.filters.SdkSuppress
import org.junit.Test

class EmojiPickerInstrumentedTest {
    @SdkSuppress(minSdkVersion = 28)
    @Test fun tapPreviewLongPressAndRecentKeepTheChosenTone() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val tone = AppPrefs.getInstance().symbols.defaultEmojiSkinTone
            val original = tone.getValue()
            try {
                tone.setValue(EmojiSkinTone.Type_4)
                val ui = PickerPageUi(instrumentation.targetContext, ThemeManager.activeTheme,
                    PickerPageUi.Density.Medium)
                ui.root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY))
                ui.root.layout(0, 0, 1080, 540)
                val key = ui.root.getChildAt(0) as TextKeyView
                val commits = mutableListOf<String>()
                ui.keyActionListener = KeyActionListener { action, _ ->
                    commits.add((action as KeyAction.CommitAction).text)
                }
                var chosen: String? = null
                ui.popupActionListener = PopupActionListener { action ->
                    when (action) {
                        is PopupAction.ShowKeyboardAction -> {
                            val variants = requireNotNull(EmojiModifier.produceSkinTones(action.keyboard.label))
                            assertFalse("👍🏽" in variants)
                            assertTrue("👍" in variants)
                            chosen = variants.first { it == "👍🏿" }
                        }
                        is PopupAction.TriggerAction -> action.outAction = KeyAction.FcitxKeyAction(requireNotNull(chosen))
                        is PopupAction.PreviewAction -> assertEquals("👍🏽", action.content)
                        else -> Unit
                    }
                }
                ui.setItems(listOf("👍", "😀"), withSkinTone = true)
                assertEquals("👍🏽", key.mainText.text.toString())
                assertEquals("😀", (ui.root.getChildAt(1) as TextKeyView).mainText.text.toString())
                key.performClick()
                fun gesture(type: CustomGestureView.GestureType) =
                    requireNotNull(key.onGestureListener).onGesture(key,
                        CustomGestureView.Event(type, false, 30f, 30f, 0, 0, 0, 0))
                gesture(CustomGestureView.GestureType.Down)
                key.performLongClick()
                assertTrue(gesture(CustomGestureView.GestureType.Up))
                assertEquals(listOf("👍🏽", "👍🏿"), commits)
                assertEquals("👍🏿", EmojiModifier.getPreferredTone("👍🏿"))
                assertEquals("✍🏽", EmojiModifier.getPreferredTone("✍️"))
                tone.setValue(EmojiSkinTone.Type_3)
                ui.setItems(listOf("👍"), withSkinTone = true)
                assertEquals("👍🏼", key.mainText.text.toString())
                ui.popupActionListener = null
                var removed: String? = null
                ui.setItems(listOf(commits.last()), withSkinTone = false) { _, word -> removed = word; true }
                key.performClick()
                assertEquals("👍🏿", commits.last())
                assertTrue(key.performLongClick())
                assertEquals("👍🏿", removed)
                assertEquals(3, commits.size)
            } finally {
                tone.setValue(original)
            }
        }
    }
}
