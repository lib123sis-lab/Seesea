// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Synthetic rows only; no personal phrase data or engine is opened. */
class DynamicSettingsListGlassTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun foregroundRowsAndOriginalBackgroundsSurviveDetach() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val panelBackground = ColorDrawable(Color.BLUE)
            val rowBackground = ColorDrawable(Color.RED)
            val content = FrameLayout(activity).apply { background = panelBackground }
            val list = RecyclerView(activity).apply {
                layoutManager = LinearLayoutManager(activity)
                adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                    override fun getItemCount() = 1
                    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder =
                        object : RecyclerView.ViewHolder(TextView(parent.context).apply {
                            text = "synthetic"
                            background = rowBackground
                            layoutParams = RecyclerView.LayoutParams(500, 120)
                        }) {}
                    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
                }
            }
            content.addView(list)
            val glass = DynamicSettingsListGlass(activity, content, list)
            val root = glass.root
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            parent.addView(root)
            try {
                glass.setActive(true)
                root.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 600, 800)
                assertTrue("Synthetic row is displayed", list.childCount > 0)
                val row = list.getChildAt(0)
                val target = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurTarget>().single()
                val blur = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurView>().single()
                assertEquals(1, target.childCount)
                assertSame(root, content.parent)
                assertNull(row.background)
                assertEquals(View.VISIBLE, blur.visibility)
                glass.setActive(false)
                assertEquals(View.GONE, blur.visibility)
                glass.detach()
                assertNull(content.parent)
                assertSame(panelBackground, content.background)
                assertSame(rowBackground, row.background)
            } finally {
                glass.detach()
                parent.removeView(root)
            }
        }
    }
}
