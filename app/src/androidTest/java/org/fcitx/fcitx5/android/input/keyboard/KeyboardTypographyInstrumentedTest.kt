// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.content.res.Configuration
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Checks actual key views. Device appearance and hit testing still need separate acceptance. */
class KeyboardTypographyInstrumentedTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun keysFollowSystemTextScaleAndFitNarrowCells() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val normalConfig = Configuration(activity.resources.configuration).apply { fontScale = 1f }
            val largeConfig = Configuration(activity.resources.configuration).apply { fontScale = 2f }
            val normalContext = activity.createConfigurationContext(normalConfig)
            val largeContext = activity.createConfigurationContext(largeConfig)
            val def = KeyDef.Appearance.Text("WXYZ", 18f)
            val normal = TextKeyView(normalContext, ThemeManager.activeTheme, def)
            val large = TextKeyView(largeContext, ThemeManager.activeTheme, def)
            assertTrue("System font scale must affect keyboard text", large.mainText.textSize > normal.mainText.textSize)
            val density = large.resources.displayMetrics.density
            val width = (40f * density).toInt()
            val height = (48f * density).toInt()
            large.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            large.layout(0, 0, width, height)
            assertTrue("Key text must remain inside its touch cell", large.mainText.width <= width)
            assertTrue("Key text must remain inside its touch cell", large.mainText.height <= height)
            assertTrue("Oversized multi-letter keys must scale to fit", large.mainText.textScaleX < 1f)
        }
    }

    @Test fun topRightAlternativeTextFitsNarrowKeyAtLargeFontScale() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val configuration = Configuration(activity.resources.configuration).apply { fontScale = 2f }
            val context = activity.createConfigurationContext(configuration)
            val key = AltTextKeyView(context, ThemeManager.activeTheme,
                KeyDef.Appearance.AltText("A", "LONG SYMBOL", 18f))
            // Exercise this layout independently of the user's punctuation-position preference.
            AltTextKeyView::class.java.getDeclaredMethod("applyTopRightAltTextPosition").apply {
                isAccessible = true
                invoke(key)
            }
            val width = (40f * context.resources.displayMetrics.density).toInt()
            val height = (48f * context.resources.displayMetrics.density).toInt()
            key.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            key.layout(0, 0, width, height)
            assertTrue("Auxiliary text stays inside key", key.altText.left >= 0 && key.altText.right <= width)
            assertTrue("Oversized auxiliary text scales to fit", key.altText.textScaleX < 1f)
        }
    }
}
