// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.calculator

import android.graphics.Rect
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.popup.PopupKeyboardUi
import org.junit.Assert.*
import org.junit.Test

/** Exercises real popup focus/trigger geometry. Host tests cannot prove Android touch behavior. */
class PopupSymbolsInstrumentedTest {
    /** 与生产逻辑同源的"字面提交"字符集（PopupPreset.popupUsesLiteralCommit）；androidTest 拿不到 app 的 internal 符号，故同值声明。 */
    private val literalCommitKeys = setOf("—", "——", "￫", "《", "》", "“", "”", "“”", "‘’")
    private fun expectedAction(key: String): KeyAction =
        if (key in literalCommitKeys) KeyAction.CommitAction(key) else KeyAction.FcitxKeyAction(key)

    @Test fun allFChoicesStayReachableAcrossCapsAndScreenEdges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            for ((width, left) in listOf(360 to 150, 360 to 0, 640 to 602)) {
                for (label in listOf("f", "F")) {
                    var dismisses = 0
                    val keys = PopupPresetTestAccess.keys(label)
                    val trigger = Rect(left, 160, left + 38, 208)
                    val ui = PopupKeyboardUi(context, ThemeManager.activeTheme,
                        Rect(0, 0, width, 240), trigger, { dismisses++ },
                        12f, 38, 48, 116, keys, keys)
                    val panelWidth = keys.size * 38
                    ui.root.measure(View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(48, View.MeasureSpec.EXACTLY))
                    ui.root.layout(0, 0, panelWidth, 48)
                    val frame = ui.fitToRoot()
                    assertTrue(frame.x >= 0)
                    assertTrue(frame.x + ui.root.width <= width)
                    assertEquals(KeyAction.FcitxKeyAction("-"), ui.onTrigger())
                    val relativeLeft = frame.x - trigger.left
                    val relativeTop = frame.y - trigger.top
                    val reachable = mutableSetOf<KeyAction>()
                    for (column in keys.indices) {
                        val x = relativeLeft + column * 38f + 19f
                        val y = relativeTop + 24f
                        assertFalse("弹层内移动不应取消手势", ui.changeFocus(x, y))
                        ui.onTrigger()?.let { reachable += it }
                    }
                    assertEquals("每个键都应能通过移动焦点到达",
                        keys.map { expectedAction(it) }.toSet(), reachable)
                    assertEquals(0, dismisses)
                    // Moving well outside the popup consumes/cancels the gesture.
                    assertTrue(ui.changeFocus(relativeLeft - 200f, relativeTop - 200f))
                    assertEquals(1, dismisses)
                }
            }
        }
    }
}
