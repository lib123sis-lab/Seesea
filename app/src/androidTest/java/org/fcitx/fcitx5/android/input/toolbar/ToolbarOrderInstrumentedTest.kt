// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.junit.Assert.*
import org.junit.Test

/** These Android interactions must run on a device; compiling this class is not execution. */
class ToolbarOrderInstrumentedTest {
    @Test fun handleOnlyReordersAfterAnExplicitActionAndKeepsDisabledEntries() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = ContextThemeWrapper(
                InstrumentationRegistry.getInstrumentation().targetContext,
                R.style.Theme_FcitxSettingsTheme
            )
            val rows = listOf(
                ToolbarManagerRow.Heading("主工具栏"),
                ToolbarManagerRow.Entry("a", "已关闭", "order", "hidden", false),
                ToolbarManagerRow.Entry("b", "启用", "order", "hidden", false),
                ToolbarManagerRow.Heading("更多面板"),
                ToolbarManagerRow.Entry("c", "更多", "grid-order", "grid-hidden", false)
            )
            var saved: Pair<String, List<String>>? = null
            val adapter = ToolbarOrderAdapter(context, rows, { if (it == "hidden") setOf("a") else emptySet() },
                { _, _ -> }, { key, values -> saved = key to values }, { _, _, _ -> })
            val recycler = RecyclerView(context)
            recycler.adapter = adapter
            adapter.attach(recycler)
            recycler.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
            recycler.layout(0, 0, 480, 600)
            fun findHandle(view: View): ToolbarDragHandle? = when (view) {
                is ToolbarDragHandle -> view
                is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findHandle(view.getChildAt(it)) }
                else -> null
            }
            val first = recycler.findViewHolderForAdapterPosition(1) ?: error("first row not bound")
            val handle = findHandle(first.itemView) ?: error("missing double-dot handle")
            handle.performClick()
            assertNull("a short tap must not reorder", saved)
            val moveDown = context.getString(R.string.i18n_m2_order_move_down)
            val down = handle.createAccessibilityNodeInfo().actionList.first { it.label?.toString() == moveDown }
            assertTrue(handle.performAccessibilityAction(down.id, null))
            assertEquals("order" to listOf("b", "a"), saved)
            val second = recycler.findViewHolderForAdapterPosition(2) ?: error("moved row not bound")
            val boundaryHandle = findHandle(second.itemView) ?: error("missing moved handle")
            val boundaryDown = boundaryHandle.createAccessibilityNodeInfo().actionList.first { it.label?.toString() == moveDown }
            assertFalse("a group boundary is never crossed", boundaryHandle.performAccessibilityAction(boundaryDown.id, null))
            assertEquals("order" to listOf("b", "a"), saved)
        }
    }
}
