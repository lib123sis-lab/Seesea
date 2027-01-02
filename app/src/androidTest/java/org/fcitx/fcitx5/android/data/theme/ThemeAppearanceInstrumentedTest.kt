// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PenguinAppearance
import android.content.Intent
import org.fcitx.fcitx5.android.input.toolbar.ToolbarActions
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.AppUtil

class ThemeAppearanceInstrumentedTest {
    @Test fun settingsToolOpensSeeseaHomeFromIme() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        lateinit var launched: Intent
        val ctx = object : android.content.ContextWrapper(app) {
            override fun startActivity(intent: Intent) { launched = intent }
        }
        AppUtil.launchSettingsHome(ctx)
        assertEquals(Intent.ACTION_RUN, launched.action)
        assertTrue(launched.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(android.content.ComponentName(app, MainActivity::class.java), launched.component)
        @Suppress("DEPRECATION")
        assertEquals(SettingsRoute.Index, launched.getParcelableExtra<SettingsRoute>(MainActivity.EXTRA_SETTINGS_ROUTE))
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
                assertEquals(PenguinAppearance.Light, ThemeManager.appearanceMode)
                assertEquals(false, ThemeManager.activeTheme.isDark)
                assertEquals(photo.name, ThemeManager.activeTheme.name)
                ToolbarActions.toggleAppearance()
                assertEquals(PenguinAppearance.Dark, ThemeManager.appearanceMode)
                assertTrue(ThemeManager.activeTheme.isDark)
                ToolbarActions.toggleAppearance()
                assertEquals(PenguinAppearance.Auto, ThemeManager.appearanceMode)
                assertTrue(prefs.followSystemDayNightTheme.getValue())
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
                ThemeManager.setNormalModeTheme(ThemePreset.MaterialLight)
                ThemeManager.setAppearance(PenguinAppearance.Dark)
                assertEquals(ThemePreset.MaterialDark.name, ThemeManager.activeTheme.name)
                ThemeManager.setAppearance(PenguinAppearance.Light)
                assertEquals(ThemePreset.MaterialLight.name, ThemeManager.activeTheme.name)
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
