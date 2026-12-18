// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemePrefs
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Isolated preference file; never edits the user's selected theme. */
class NightModePreferencesInstrumentedTest {
    @Test fun explicitModesSurviveNewProviderWithoutReplacingOriginalTheme() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-night-mode-${System.nanoTime()}"
        val storage = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            val initial = ThemePrefs(storage)
            initial.penguinEnabled.setValue(false)
            initial.normalModeTheme.setValue(ThemePreset.NordLight)
            initial.followSystemDayNightTheme.setValue(false)
            initial.originalAppearance.setValue(ThemePrefs.PenguinAppearance.Dark)
            val reopened = ThemePrefs(storage)
            assertFalse(reopened.penguinEnabled.getValue())
            assertEquals(ThemePrefs.PenguinAppearance.Dark, reopened.originalAppearance.getValue())
            assertEquals(ThemePreset.NordLight.name, reopened.normalModeTheme.getValue().name)
            reopened.penguinAppearance.setValue(ThemePrefs.PenguinAppearance.Light)
            assertEquals(ThemePrefs.PenguinAppearance.Light, ThemePrefs(storage).penguinAppearance.getValue())
            assertEquals(ThemePrefs.PenguinAppearance.Dark, ThemePrefs(storage).originalAppearance.getValue())
        } finally {
            storage.edit().clear().commit()
        }
    }
}
