// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.input.bar.ui.idle.ButtonsBarUi
import org.fcitx.fcitx5.android.design.DesignTokens
import org.junit.Assert.*
import org.junit.Test
import splitties.dimensions.dp

class ToolbarSettingsWidthTest {
    @Test fun expandedFourCharacterWordNeverWrapsEvenInNarrowCells() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val ui = org.fcitx.fcitx5.android.input.candidates.CandidateItemUi(
                context, ThemeManager.activeTheme, expanded = true)
            ui.text.text = "新年快乐"
            val width = context.dp(56)
            val height = context.dp(48)
            ui.text.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            ui.text.layout(0, 0, width, height)
            assertEquals(1, ui.text.lineCount)
        }
    }

    @Test fun themeSlotFollowsLiveCharacterChanges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val plain = ThemeManager.getAllThemes().first { !ThemeManager.isCharacter(it) }
            val theme = Theme.Runtime(plain)
            val ui = ButtonsBarUi(context, theme)
            assertNull(ui.themeButton.parent)
            for (character in listOf(PenguinTheme.Light, PenguinTheme.Dark)) {
                theme.update(character)
                assertEquals("penguin" in ToolbarPreferences.visibleMain(context), ui.themeButton.parent === ui.root)
                theme.update(plain)
                assertNull(ui.themeButton.parent)
            }
        }
    }

    @Test fun settingsUsesOnlyAnAvailableFullSlotAndRespondsToWidthChanges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val ui = ButtonsBarUi(context, ThemeManager.activeTheme)
            val before = ToolbarPreferences.preferences(context).all.toMap()
            val others = (0 until ui.root.childCount).map(ui.root::getChildAt)
                .filter { it !== ui.settingsButton }
            val size = context.dp(DesignTokens.Size.touchTarget)
            val needed = (others.size + 2) * size
            fun layout(width: Int) {
                repeat(2) {
                    ui.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY))
                    ui.root.layout(0, 0, width, size)
                }
            }
            layout(needed * 2)
            assertEquals(View.GONE, ui.settingsButton.visibility)
            val back = View(context)
            ui.leading = back
            ui.rebuild()
            assertSame(ui.settingsButton, ui.root.getChildAt(ui.root.childCount - 1))
            layout(needed - 1)
            assertEquals(View.GONE, ui.settingsButton.visibility)
            assertEquals(listOf(back) + others, (0 until ui.root.childCount).map(ui.root::getChildAt)
                .filter { it !== ui.settingsButton })
            layout(needed)
            assertEquals(View.VISIBLE, ui.settingsButton.visibility)
            assertEquals(size, ui.settingsButton.width)
            assertTrue(ui.settingsButton.left >= 0 && ui.settingsButton.right <= ui.root.width)
            others.forEach { assertEquals(size, it.width) }
            layout(size)
            assertEquals(View.GONE, ui.settingsButton.visibility)
            layout(needed)
            assertEquals(View.VISIBLE, ui.settingsButton.visibility)
            assertEquals(before, ToolbarPreferences.preferences(context).all.toMap())
        }
    }
}
