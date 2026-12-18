// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.settings.ProgressFragment
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Tests the asynchronous list host without opening the real input engine or user data. */
class ProgressSettingsGlassTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    class SyntheticListPage : ProgressFragment() {
        override suspend fun initialize(): View = CoordinatorLayout(requireContext()).apply {
            addView(RecyclerView(context).apply { contentDescription = "synthetic list" })
            addView(TextView(context).apply { text = "foreground action" })
        }
    }

    @Test fun asynchronousListIsWrappedAndPausesWithoutMovingControlsIntoBackdrop() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = activityRule.activity
        lateinit var container: FrameLayout
        val page = SyntheticListPage()
        instrumentation.runOnMainSync {
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            container = FrameLayout(activity).apply { id = View.generateViewId() }
            parent.addView(container)
            activity.supportFragmentManager.beginTransaction().add(container.id, page).commitNow()
        }
        try {
            val deadline = System.currentTimeMillis() + 5000
            var root: SettingsBlurRoot? = null
            while (root == null && System.currentTimeMillis() < deadline) {
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    root = (page.view as? FrameLayout)?.let { host ->
                        (0 until host.childCount).map(host::getChildAt).filterIsInstance<SettingsBlurRoot>().singleOrNull()
                    }
                }
                if (root == null) Thread.sleep(25)
            }
            instrumentation.runOnMainSync {
                val surface = requireNotNull(root)
                val target = (0 until surface.childCount).map(surface::getChildAt).filterIsInstance<BlurTarget>().single()
                val blur = (0 until surface.childCount).map(surface::getChildAt).filterIsInstance<BlurView>().single()
                val content = (0 until surface.childCount).map(surface::getChildAt).filterIsInstance<CoordinatorLayout>().single()
                assertEquals(1, target.childCount)
                assertTrue((0 until content.childCount).map(content::getChildAt).any { it is RecyclerView })
                assertTrue((0 until content.childCount).map(content::getChildAt).any { it is TextView })
                assertEquals(View.VISIBLE, blur.visibility)
                activity.supportFragmentManager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.STARTED).commitNow()
                assertEquals(View.GONE, blur.visibility)
                activity.supportFragmentManager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.RESUMED).commitNow()
                assertEquals(View.VISIBLE, blur.visibility)
            }
        } finally {
            instrumentation.runOnMainSync {
                activity.supportFragmentManager.beginTransaction().remove(page).commitNow()
                (container.parent as ViewGroup).removeView(container)
            }
        }
    }
}
