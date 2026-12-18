// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import eightbitlab.com.blurview.BlurView
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.settings.GlassDynamicListFragment
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeListAdapter
import org.fcitx.fcitx5.android.data.theme.Theme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class StandaloneSettingsGlassTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    class ListPage : GlassDynamicListFragment() {
        lateinit var content: FrameLayout
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            val list = RecyclerView(requireContext())
            content = FrameLayout(requireContext()).apply { addView(list) }
            return wrapDynamicList(content, list)
        }
    }

    @Test fun standaloneListKeepsForegroundAndStopsWhilePaused() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            parent.addView(container)
            val page = ListPage()
            try {
                activity.supportFragmentManager.beginTransaction().add(container.id, page).commitNow()
                val root = page.requireView() as SettingsBlurRoot
                assertSame(root, page.content.parent)
                val blur = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurView>().single()
                assertEquals(View.VISIBLE, blur.visibility)
                activity.supportFragmentManager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.STARTED).commitNow()
                assertEquals(View.GONE, blur.visibility)
                activity.supportFragmentManager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.RESUMED).commitNow()
                assertEquals(View.VISIBLE, blur.visibility)
                activity.supportFragmentManager.beginTransaction().remove(page).commitNow()
                assertNull(page.content.parent)
            } finally {
                if (page.isAdded) activity.supportFragmentManager.beginTransaction().remove(page).commitNow()
                parent.removeView(container)
            }
        }
    }

    @Test fun themePreviewCardKeepsItsOwnTouchTargetAndMovesTheBlurMask() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val list = RecyclerView(activity)
            var selected = false
            val adapter = object : ThemeListAdapter() {
                override fun onAddNewTheme() { selected = true }
                override fun onSelectTheme(theme: Theme) = Unit
                override fun onEditTheme(theme: Theme.Custom) = Unit
                override fun onExportTheme(theme: Theme.Custom) = Unit
            }
            val holder = adapter.onCreateViewHolder(list, ThemeListAdapter.ADD_THEME)
            adapter.onBindViewHolder(holder, 0)
            val ui = requireNotNull(holder.ui) { "ADD_THEME row must have a theme UI" }
            assertSame(holder.itemView, ui.root.parent)
            assertTrue(ui.root.performClick())
            assertTrue(selected)

            val content = FrameLayout(activity)
            val card = View(activity)
            content.addView(card, FrameLayout.LayoutParams(120, 80))
            val root = SettingsBlurRoot(activity, content, card, cardRadiusDp = 18f)
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            parent.addView(root)
            try {
                root.setBackdrop(ColorDrawable(Color.BLUE), true)
                root.setHostActive(true)
                root.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 400, 500)
                val update = SettingsBlurRoot::class.java.getDeclaredMethod("updateCardMask").apply { isAccessible = true }
                val hash = SettingsBlurRoot::class.java.getDeclaredField("maskHash").apply { isAccessible = true }
                update.invoke(root)
                val before = hash.getInt(root)
                card.translationX = 30f
                update.invoke(root)
                assertNotEquals(before, hash.getInt(root))
            } finally {
                root.setHostActive(false)
                parent.removeView(root)
            }
        }
    }
}
