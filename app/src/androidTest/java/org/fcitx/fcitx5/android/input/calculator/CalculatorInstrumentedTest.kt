// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.calculator

import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.idle.ButtonsBarUi
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import org.junit.Assert.*
import org.junit.Test

/** Compiled for future device execution; host builds do not prove rendered layout. */
class CalculatorInstrumentedTest {
    @Test fun toolbarContainsClipboardCalculatorMoreWithoutHiddenControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val ui = ButtonsBarUi(context, ThemeManager.activeTheme)
            val visible = ToolbarPreferences.visibleMain(context).filter {
                it != "penguin" || ThemeManager.isCharacter()
            }
            assertEquals(visible.size + 1, ui.root.childCount) // Includes the hidden settings slot.
            assertEquals("penguin" in visible, ui.themeButton.parent === ui.root)
            assertEquals(context.getString(R.string.clipboard), ui.clipboardButton.contentDescription)
            assertEquals(context.getString(R.string.i18n_m2_toolbar_calculator), ui.calculatorButton.contentDescription)
        }
    }
    @Test fun installedCalculatorUsesDecimalArithmeticAndRejectsDivisionByZero() {
        val state = CalculatorState()
        for (key in listOf("0", ".", "1", "+", "0", ".", "2")) state.press(key)
        assertEquals("0.3", state.result)
        state.clear()
        for (key in listOf("1", "÷", "0")) state.press(key)
        assertNull(state.result)
        assertTrue(state.error.isNotEmpty())
    }
}
