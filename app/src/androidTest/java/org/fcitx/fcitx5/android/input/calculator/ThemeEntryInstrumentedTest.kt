// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.calculator

import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import com.google.android.material.card.MaterialCardView
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.TitleUi
import org.fcitx.fcitx5.android.input.dialog.PenguinThemeDialog
import org.junit.Assert.*
import org.junit.Test

/** Real Android construction tests. Must be executed on a device, not merely compiled. */
class ThemeEntryInstrumentedTest {
    @Test fun themePickerCreatesWithActualImeThemeWithoutActivityLaunch() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.runOnMainSync {
            val context = ContextThemeWrapper(i.targetContext, R.style.Theme_InputViewTheme)
            var launched = false
            val dialog = PenguinThemeDialog.build(context, { true }, { launched = true })
            val prefs = ThemeManager.prefs
            val enabled = prefs.penguinEnabled.getValue()
            val mascot = prefs.mascotTheme.getValue()
            val appearance = prefs.penguinAppearance.getValue()
            val ordinary = prefs.normalModeTheme.getValue()
            try {
                // Calls Dialog.onCreate/installContent; Builder.create alone misses this crash.
                dialog.create()
                assertFalse(launched)
                fun cards(view: View): List<MaterialCardView> = when (view) {
                    is MaterialCardView -> listOf(view)
                    is ViewGroup -> (0 until view.childCount).flatMap { cards(view.getChildAt(it)) }
                    else -> emptyList()
                }
                val choices = cards(dialog.window!!.decorView)
                assertEquals(2, choices.size)
                choices[0].performClick()
                assertTrue(prefs.penguinEnabled.getValue())
                assertEquals(org.fcitx.fcitx5.android.data.theme.ThemePrefs.MascotTheme.Penguin, prefs.mascotTheme.getValue())
                assertEquals(appearance, prefs.penguinAppearance.getValue())
                choices[1].performClick()
                assertFalse(prefs.penguinEnabled.getValue())
                assertEquals(ordinary, prefs.normalModeTheme.getValue())
                assertFalse(launched)
            } finally {
                dialog.dismiss()
                prefs.mascotTheme.setValue(mascot)
                prefs.penguinAppearance.setValue(appearance)
                prefs.penguinEnabled.setValue(enabled)
            }
        }
    }
    @Test fun handwritingToolbarCleanupRestoresWorkingReturnButton() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.runOnMainSync {
            val ui = TitleUi(i.targetContext, ThemeManager.activeTheme)
            val back = ui.root.getChildAt(0)
            var returned = false
            ui.addExtension(View(i.targetContext), false)
            assertEquals(View.GONE, back.visibility)
            ui.removeExtension()
            ui.setTitle("计算器")
            ui.setReturnButtonOnClickListener { returned = true }
            assertEquals(View.VISIBLE, back.visibility)
            back.performClick()
            assertTrue(returned)
        }
    }
}
