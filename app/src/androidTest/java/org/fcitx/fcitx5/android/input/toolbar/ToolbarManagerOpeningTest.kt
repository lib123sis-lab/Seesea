// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import android.app.Dialog
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Full settings-host window test; compilation does not mean it ran on Android. */
class ToolbarManagerOpeningTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun opensRealManagerWithActivityWindowAndBindsRows() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            var shown: Dialog? = null
            try {
                ToolbarPreferences.showDialog(activity) {
                    shown = it
                    assertSame(activity.windowManager,
                        it.context.getSystemService(android.content.Context.WINDOW_SERVICE))
                    it.show() // Exercises attachment, not just Builder.create().
                }
                val dialog = shown ?: error("manager callback not invoked")
                assertTrue(dialog.isShowing)
                val decor = dialog.window!!.decorView
                decor.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.AT_MOST))
                decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
                fun list(view: View): RecyclerView? = when (view) {
                    is RecyclerView -> view
                    is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { list(view.getChildAt(it)) }
                    else -> null
                }
                val recycler = list(decor) ?: error("manager list missing")
                assertTrue(recycler.adapter!!.itemCount > 2)
                assertNotNull(recycler.findViewHolderForAdapterPosition(1))
            } finally {
                shown?.dismiss()
            }
        }
    }

    @Test fun lastRowFitsAndIsReachableInShortWindow() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            var shown: Dialog? = null
            try {
                ToolbarPreferences.showDialog(activityRule.activity) { shown = it; it.show() }
                val decor = shown!!.window!!.decorView
                fun list(view: View): RecyclerView? = when (view) {
                    is RecyclerView -> view
                    is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { list(view.getChildAt(it)) }
                    else -> null
                }
                // 弹窗自身按屏高 88% 定高，所以这里也按真实屏高测量。
                // 旧的写死 700px 在 density 2.75 的机器上只有 254dp，被标题+说明+按钮吃完后
                // weight=1 的列表变 0 高，是被测环境假设错，不是列表真的没有空间。
                val shortWindowHeight =
                    (activityRule.activity.resources.displayMetrics.heightPixels * 0.88f).toInt()
                fun layout() {
                    decor.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(shortWindowHeight, View.MeasureSpec.EXACTLY))
                    decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
                }
                layout()
                val recycler = list(decor) ?: error("manager list missing")
                assertTrue("list must have room to scroll", recycler.height > 0)
                val last = recycler.adapter!!.itemCount - 1
                recycler.scrollToPosition(last)
                layout()
                val child = recycler.findViewHolderForAdapterPosition(last)?.itemView
                assertNotNull("last row must be reachable", child)
                assertTrue("last row must fit in list", child!!.bottom <= recycler.height - recycler.paddingBottom)
            } finally { shown?.dismiss() }
        }
    }
}
