/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class KeyAppearanceLayoutInstrumentedTest {
    private class EdgeKey(context: Context, theme: Theme) :
        TextKeyView(context, theme, KeyDef.Appearance.Text("Q", 18f)) {
        var layoutRequests = 0
            private set

        override fun requestLayout() {
            layoutRequests++
            super.requestLayout()
        }

        fun repeatLayout() {
            layoutRequests = 0
            super.onLayout(false, 0, 0, width, height)
        }

        fun appearanceWidth(): Int = appearanceView.width
        fun appearanceLeft(): Int = appearanceView.left
    }

    @Test fun stableAppearanceMarginsDoNotRequestAnotherLayout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val key = EdgeKey(instrumentation.targetContext, ThemeManager.activeTheme)
            key.layoutMarginLeft = 0.25f
            key.layoutMarginRight = 0.1f
            fun layout(w: Int, h: Int) {
                key.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                key.layout(0, 0, w, h)
            }
            for ((width, height) in listOf(121 to 90, 201 to 80, 121 to 90)) {
                layout(width, height)
                val initialBounds = Rect(key.bounds)
                assertEquals((width * 0.25f).roundToInt(), key.appearanceLeft())
                assertEquals((width * (1f - 0.25f - 0.1f)).roundToInt(), key.appearanceWidth())
                assertTrue(initialBounds.width() > 0)
                key.repeatLayout()
                assertEquals(initialBounds, key.bounds)
                assertEquals("Unchanged appearance margins must not propagate requestLayout", 0, key.layoutRequests)
            }
        }
    }
}
