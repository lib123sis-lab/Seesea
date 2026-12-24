// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.graphics.Typeface
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class KeyboardTypefaceInstrumentedTest {
    @Test fun defaultPreservesExistingTypefaceAndSelectionsKeepStyle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = TextView(instrumentation.targetContext)
            val original = Typeface.create("sans-serif", Typeface.BOLD_ITALIC)
            view.typeface = original
            KeyboardTypeface.apply(view, KeyboardFontFamily.Default)
            assertSame(original, view.typeface)
            for (family in listOf(KeyboardFontFamily.MiSans, KeyboardFontFamily.HarmonyOS)) {
                view.typeface = original
                KeyboardTypeface.apply(view, family)
                assertEquals(Typeface.BOLD_ITALIC, view.typeface.style)
                org.junit.Assert.assertNotSame(original, view.typeface)
            }
        }
    }
}
