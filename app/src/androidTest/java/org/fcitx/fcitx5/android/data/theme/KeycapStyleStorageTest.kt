// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.UUID

class KeycapStyleStorageTest {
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
            tinted.copy(glass = false, gradientMotion = false).save(context, b)
            assertEquals(tinted, KeycapStyle.read(context, a))
            assertEquals(tinted.copy(glass = false, gradientMotion = false), KeycapStyle.read(context, b))
            val neutral = KeycapStyle(opacity = 0, tints = listOf(ThemeTint(-1), ThemeTint(-2)), primaryColorIndex = 1)
            neutral.save(context, a)
            assertEquals(neutral, KeycapStyle.read(context, a))
            tinted.copy(tints = listOf(ThemeTint(-1))).save(context, a)
            assertFalse(store.contains("primaryColorIndex:$a"))
            assertFalse(store.all.keys.any { it.startsWith("tint") && it.endsWith(":$a") })
            assertEquals(KeycapStyle(), KeycapStyle.read(context, a))
            assertEquals(tinted.copy(glass = false, gradientMotion = false), KeycapStyle.read(context, b))
            tinted.save(context, b)
            assertFalse(store.contains("gradientMotion:$b"))
            assertEquals(tinted, KeycapStyle.read(context, b))
        } finally {
            val edit = store.edit()
            store.all.keys.filter { it.endsWith(":$a") || it.endsWith(":$b") }.forEach { edit.remove(it) }
            edit.commit()
        }
    }
}
