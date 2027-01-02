/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedOffer
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SymbolArithmeticBarInstrumentedTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun categoriesRemainScrollableAndResultCommitsOnce() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val activity: android.app.Activity = activityRule.activity
            val density = activity.resources.displayMetrics.density
            fun dp(value: Int) = (value * density + .5f).toInt()
            val categories = listOf(PickerData.RecentlyUsedCategory) + PickerData.Symbol.map { it.first }
            val tabs = PickerTabsUi(activity, ThemeManager.activeTheme).apply { setTabs(categories) }
            val snapshot = ArithmeticCommittedOffer.Snapshot(1, Any(), 1, 5)
            var current: ArithmeticCommittedOffer.Offer? = ArithmeticCommittedOffer.Offer(snapshot, "12*8=", "96")
            var commits = 0
            val bar = SymbolArithmeticBar(activity, ThemeManager.activeTheme, tabs, categories,
                { current }, { offer ->
                    if (current !== offer) false else { commits++; current = null; true }
                })
            val parent = FrameLayout(activity)
            activity.addContentView(parent, FrameLayout.LayoutParams(dp(400), dp(48)))
            parent.addView(bar, FrameLayout.LayoutParams(dp(400), dp(48)))
            try {
                bar.activate()
                fun layout(width: Int) {
                    bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(dp(48), View.MeasureSpec.EXACTLY))
                    bar.layout(0, 0, width, dp(48))
                    // Visibility may change on the first size callback.
                    bar.forceLayout()
                    bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(dp(48), View.MeasureSpec.EXACTLY))
                    bar.layout(0, 0, width, dp(48))
                }
                layout(dp(400))
                assertEquals(View.VISIBLE, bar.resultButton.visibility)
                assertTrue("result width=${bar.resultButton.width} minimum=${dp(48)}", bar.resultButton.width >= dp(48))
                assertTrue(bar.resultButton.contentDescription.toString().contains("96"))
                assertTrue(bar.categoryScroll.width >= dp(48))
                assertTrue("tabs width=${tabs.root.width} minimum=${dp(48) * categories.size}",
                    tabs.root.width >= dp(48) * categories.size)
                for (i in categories.indices) {
                    val tab = tabs.root.getChildAt(i)
                    assertTrue("category $i width=${tab.width} minimum=${dp(48)}", tab.width >= dp(48))
                    assertTrue("category $i accessible label", !tabs.root.getChildAt(i).contentDescription.isNullOrBlank())
                }
                layout(dp(96))
                assertEquals(View.VISIBLE, bar.resultButton.visibility)
                assertTrue(bar.resultButton.width >= dp(48))
                assertTrue(bar.categoryScroll.width >= dp(48))
                assertTrue("all categories remain reachable", bar.categoryScroll.canScrollHorizontally(1))
                layout(dp(400))
                bar.resultButton.performClick()
                bar.resultButton.performClick()
                assertEquals(1, commits)
                assertEquals(View.GONE, bar.resultButton.visibility)

                current = ArithmeticCommittedOffer.Offer(snapshot, "12*8=", "96")
                layout(dp(80))
                assertEquals(View.GONE, bar.resultButton.visibility)
                assertTrue("categories remain present at narrow widths", bar.categoryScroll.width > 0)
                bar.deactivate()
                bar.resultButton.performClick()
                assertEquals(1, commits)
            } finally {
                bar.deactivate()
                (parent.parent as? android.view.ViewGroup)?.removeView(parent)
            }
        }
    }
}
