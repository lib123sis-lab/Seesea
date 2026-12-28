// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.graphics.Typeface
import androidx.core.widget.TextViewCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Real view configuration only; device visual and IME gesture acceptance remain separate. */
class HandwritingControlsInstrumentedTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun bottomControlPreservesActionAndUsesScalableSystemTypography() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val button = MaterialButton(activityRule.activity)
            button.text = "撤销"
            button.contentDescription = "撤销最后一笔"
            var clicks = 0
            button.setOnClickListener { clicks++ }
            val theme = ThemeManager.activeTheme
            HandwritingControlStyle.apply(button, theme)
            assertEquals(ThemeManager.prefs.fontInk(theme.keyTextColor), button.currentTextColor)
            assertEquals(button.currentTextColor, requireNotNull(button.iconTint).defaultColor)
            assertEquals(Typeface.DEFAULT, button.typeface)
            assertEquals(1, button.maxLines)
            assertTrue(TextViewCompat.getAutoSizeMinTextSize(button) > 0)
            assertTrue(TextViewCompat.getAutoSizeMaxTextSize(button) >= TextViewCompat.getAutoSizeMinTextSize(button))
            assertEquals("撤销最后一笔", button.contentDescription)
            button.performClick()
            assertEquals(1, clicks)
        }
    }
}
