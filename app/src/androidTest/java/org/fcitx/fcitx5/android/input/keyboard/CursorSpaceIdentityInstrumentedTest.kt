// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.junit.Assert.*
import org.junit.Test

/** Uses real keyboard views; a mini-space must keep its separate historical behavior. */
class CursorSpaceIdentityInstrumentedTest {
    @Test fun actualSpaceIsClassifiedAndMiniSpaceAndOtherKeysAreNot() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val full = TextKeyboard(context, ThemeManager.activeTheme)
            val number = NumberKeyboard(context, ThemeManager.activeTheme)
            val classify = Class.forName("org.fcitx.fcitx5.android.input.keyboard.CursorTouchpadKt")
                .getDeclaredMethod("isSpaceKey", View::class.java).apply { isAccessible = true }
            assertTrue(classify.invoke(null, full.space) as Boolean)
            assertFalse(classify.invoke(null, full.backspace) as Boolean)
            assertFalse(classify.invoke(null, number.findViewById<View>(R.id.button_mini_space)) as Boolean)
            assertFalse(classify.invoke(null, View(context).apply { id = R.id.button_space }) as Boolean)
        }
    }
}
