// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PenguinAppearance
import org.fcitx.fcitx5.android.input.toolbar.ToolbarActions

class ThemeAppearanceInstrumentedTest {
    @Test fun systemSettingsStartsAtAndroidHomeFromIme() {
        val intent = ToolbarActions.systemSettingsIntent()
        assertEquals(android.provider.Settings.ACTION_SETTINGS, intent.action)
        assertTrue(intent.flags and android.content.Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(null, intent.component)
    }

    @Test
    fun cyclePreservesArtworkAndIgnoresUnrelatedSlots() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val prefs = ThemeManager.prefs
            val enabled = prefs.penguinEnabled.getValue()
            val follow = prefs.followSystemDayNightTheme.getValue()
            val original = prefs.originalAppearance.getValue()
            val family = prefs.appearanceFamily.getValue()
            val normal = prefs.normalModeTheme.getValue()
            val light = prefs.lightModeTheme.getValue()
            val dark = prefs.darkModeTheme.getValue()
            try {
                prefs.followSystemDayNightTheme.setValue(false)
                prefs.lightModeTheme.setValue(ThemePreset.MaterialLight)
                prefs.darkModeTheme.setValue(ThemePreset.MaterialDark)
                val photo = ThemeManager.getTheme("Everest") as Theme.Builtin
                ThemeManager.setNormalModeTheme(photo)
                ThemeManager.setAppearance(PenguinAppearance.Auto)
                val wasDark = ThemeManager.activeTheme.isDark
                ToolbarActions.toggleAppearance()
                assertEquals(!wasDark, ThemeManager.activeTheme.isDark)
                assertEquals(photo.name, ThemeManager.activeTheme.name)
                ToolbarActions.toggleAppearance()
                assertEquals(wasDark, ThemeManager.activeTheme.isDark)
                ThemeManager.setAppearance(PenguinAppearance.Light)
                ThemeManager.cycleAppearance()
                val night = ThemeManager.activeTheme as Theme.Builtin
                assertEquals(photo.name, night.name)
                assertTrue(night.isDark)
                assertEquals(photo.backgroundAsset, night.backgroundAsset)
                ThemeManager.cycleAppearance()
                assertEquals(photo.name, ThemeManager.activeTheme.name)
                ThemeManager.cycleAppearance()
                assertEquals(photo, ThemeManager.activeTheme)
                assertEquals(ThemePreset.MaterialDark.name, prefs.darkModeTheme.getValue().name)
                assertEquals(ThemePreset.MaterialLight.name, prefs.lightModeTheme.getValue().name)
                ThemeManager.setNormalModeTheme(ThemeManager.getTheme("DawnMistLight")!!)
                ThemeManager.setAppearance(PenguinAppearance.Dark)
                assertEquals("DawnMistDark", ThemeManager.activeTheme.name)
                ThemeManager.setAppearance(PenguinAppearance.Light)
                assertEquals("DawnMistLight", ThemeManager.activeTheme.name)
            } finally {
                prefs.normalModeTheme.setValue(normal)
                prefs.lightModeTheme.setValue(light)
                prefs.darkModeTheme.setValue(dark)
                prefs.originalAppearance.setValue(original)
                prefs.appearanceFamily.setValue(family)
                prefs.followSystemDayNightTheme.setValue(follow)
                prefs.penguinEnabled.setValue(enabled)
            }
        }
    }
}
