// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.theme.ThemeTint
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SettingsPalettePreviewTest {
    @Test fun previewIsLiveButOnlySavingChangesTheActivityPalette() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val theme = ThemePreset.MaterialLight.copy(name = UUID.randomUUID().toString())
        val owner = Any()
        val tint = ThemeTint(0xff803537.toInt(), shade = -20, rich = 50)
        val changed = KeycapStyle(tints = listOf(tint), primaryColorIndex = 0)
        fun committed() = SettingsPalette.saved(context, theme, false)
        fun current() = SettingsPalette.resolve(theme, false, SettingsPalette.isTablet(context))
        runner.runOnMainSync {
            try {
                val initial = committed()
                assertEquals(initial, current())
                ThemeManager.previewColor(owner, theme, tint.adjustedColor())
                val preview = current()
                assertEquals(tint.adjustedColor(), preview.primaryColor)
                assertNotEquals(initial, preview)
                assertEquals(initial, committed())
                changed.save(context, theme.name)
                ThemeManager.endColorPreview(owner)
                assertEquals(preview, committed())
                assertEquals(preview, current())

                ThemeManager.previewColor(owner, theme, null)
                assertEquals(initial, current())
                assertEquals(preview, committed())
                ThemeManager.endColorPreview(owner)
                assertEquals(preview, current())
                KeycapStyle().save(context, theme.name)
                assertEquals(initial, committed())
                assertEquals(initial, current())
            } finally {
                ThemeManager.endColorPreview(owner)
                val store = context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE)
                val edit = store.edit()
                store.all.keys.filter { it.endsWith(":" + theme.name) }.forEach { edit.remove(it) }
                edit.apply()
            }
        }
    }
}
