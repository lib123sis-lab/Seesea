// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeAdjustmentControls
import java.util.UUID

class KeycapStyleStorageTest {
    @Test fun resetCanBeDiscardedOrAppliedWithoutChangingTheOtherThemesOrAssets() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val isolated = "theme-reset-${UUID.randomUUID()}"
        val context = object : android.content.ContextWrapper(target) {
            override fun getSharedPreferences(name: String?, mode: Int): android.content.SharedPreferences =
                target.getSharedPreferences(isolated, mode)
        }
        val photo = ThemePreset.MaterialLight.deriveCustomBackground("photo", "crop", "original", 100)
        val imported = ThemePreset.MaterialDark.deriveCustomBackground("skin", "skin-crop", "skin-src", 100)
            .copy(imported = ImportedLayout(tools = listOf("calculator"), barColor = 0xff228855.toInt()))
        val themes = listOf(ThemeManager.UniverseThemes.first(),
            (ThemeManager.SceneryThemes + ThemeManager.LandmarkThemes).first { it.name == "Seine" },
            photo, imported, ThemePreset.MaterialLight, ThemePreset.MaterialDark)
        val altered = KeycapStyle(blur = 37, opacity = 0, roundness = 83, brightness = 135,
            photoBlur = 50, tone = -23, celestialMotion = true, waterMotion = true, photoMotion = true,
            glass = false, tints = listOf(ThemeTint(-1)), primaryColorIndex = 0,
            profile = KeycapProfile.ROUND, capOptions = 63)
        try {
            for (selected in themes) {
                for (theme in themes) altered.save(context, theme.name)
                val draft = ThemeAdjustmentControls.defaults(selected)
                assertEquals(KeycapStyle(), draft)
                assertEquals(altered, KeycapStyle.read(context, selected.name))
                draft.save(context, selected.name)
                for (theme in themes) assertEquals(theme.name,
                    if (theme == selected) KeycapStyle() else altered, KeycapStyle.read(context, theme.name))
            }
            assertEquals("original", photo.backgroundImage?.srcFilePath)
            assertEquals("skin-src", imported.backgroundImage?.srcFilePath)
            assertEquals(listOf("calculator"), imported.imported?.tools)
        } finally {
            target.getSharedPreferences(isolated, Context.MODE_PRIVATE).edit().clear().commit()
            if (android.os.Build.VERSION.SDK_INT >= 24) target.deleteSharedPreferences(isolated)
        }
    }

    @Test fun unchangedCelestialToneReusesItsFilterAcrossGlassAndOpacityEdits() {
        val original = KeycapStyle(tone = -25)
        val finish = requireNotNull(BackdropFinish.forScene(original, true))
        org.junit.Assert.assertSame(finish, BackdropFinish.forScene(original.copy(glass = false, opacity = 0), true, finish))
        org.junit.Assert.assertNotSame(finish, BackdropFinish.forScene(original.copy(tone = 16), true, finish))
        org.junit.Assert.assertNull(BackdropFinish.forScene(original.copy(tone = 0), true, finish))
        org.junit.Assert.assertNull(BackdropFinish.forScene(original, false, finish))
    }

    @Test fun resettingBrightnessPreservesOtherThemeSettingsAndTheSecondTheme() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE)
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        try {
            val base = KeycapStyle(opacity = 62, roundness = 51, tone = -11, glass = false)
            base.copy(brightness = 0).save(context, first)
            base.copy(brightness = 79).save(context, second)
            assertEquals(base.copy(brightness = 0), KeycapStyle.read(context, first))
            KeycapStyle.read(context, first).copy(brightness = 100).save(context, first)
            assertFalse(store.contains("brightness:$first"))
            assertEquals(base, KeycapStyle.read(context, first))
            assertEquals(base.copy(brightness = 79), KeycapStyle.read(context, second))
        } finally {
            val edit = store.edit()
            store.all.keys.filter { it.endsWith(":$first") || it.endsWith(":$second") }.forEach { edit.remove(it) }
            edit.commit()
        }
    }

    @Test fun switchingOffOrResettingOneThemeDoesNotChangeAnother() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE)
        val a = UUID.randomUUID().toString()
        val b = UUID.randomUUID().toString()
        try {
            store.edit().putInt("glassBlur:$a", 45).putInt("sceneryPhoto:$a", 1).apply()
            val tinted = KeycapStyle(tints = listOf(ThemeTint(-1), ThemeTint(-100, -10, 30)))
            tinted.save(context, a)
            assertFalse(store.contains("glassBlur:$a"))
            assertFalse(store.contains("sceneryPhoto:$a"))
            tinted.copy(glass = false).save(context, b)
            assertEquals(tinted, KeycapStyle.read(context, a))
            assertEquals(tinted.copy(glass = false), KeycapStyle.read(context, b))
            val neutral = KeycapStyle(opacity = 0, tints = listOf(ThemeTint(-1), ThemeTint(-2)), primaryColorIndex = 1)
            neutral.save(context, a)
            assertEquals(neutral, KeycapStyle.read(context, a))
            tinted.copy(tints = listOf(ThemeTint(-1))).save(context, a)
            assertFalse(store.contains("primaryColorIndex:$a"))
            assertFalse(store.all.keys.any { it.startsWith("tint") && it.endsWith(":$a") })
            assertEquals(KeycapStyle(), KeycapStyle.read(context, a))
            assertEquals(tinted.copy(glass = false), KeycapStyle.read(context, b))
            tinted.save(context, b)
            assertEquals(tinted, KeycapStyle.read(context, b))
        } finally {
            val edit = store.edit()
            store.all.keys.filter { it.endsWith(":$a") || it.endsWith(":$b") }.forEach { edit.remove(it) }
            edit.commit()
        }
    }
}
