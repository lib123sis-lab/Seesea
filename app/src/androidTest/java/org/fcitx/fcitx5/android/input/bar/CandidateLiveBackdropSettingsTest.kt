// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.os.Build
import androidx.navigation.fragment.NavHostFragment
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.allViews
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.CandidateBarBackgroundStore
import org.fcitx.fcitx5.android.data.theme.IsolatedCandidateTestContext
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeListFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** Does not enable accessibility or capture a window. */
class CandidateLiveBackdropSettingsTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun systemAndCustomBlurDefaultsRespectExplicitFalse() {
        val context = IsolatedCandidateTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            assertEquals(Build.VERSION.SDK_INT >= 31, CandidateBarBackgroundStore.blurEnabled(context))
            CandidateBarBackgroundStore.setBlurEnabled(context, false)
            assertFalse(CandidateBarBackgroundStore.blurEnabled(context))
        } finally {
            context.close()
        }
    }

    @Test fun themeOffersOneSupportedBlurControl() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun host() = activityRule.activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        instrumentation.runOnMainSync { host().navController.navigate(SettingsRoute.Theme) }
        // Gallery rows are bound asynchronously after the first RecyclerView layout.
        val deadline = android.os.SystemClock.uptimeMillis() + 8000
        var ready = false
        while (!ready && android.os.SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                ready = host().requireView().findViewById<android.view.View>(R.id.candidate_bar_background) != null
            }
            if (!ready) android.os.SystemClock.sleep(40)
        }
        instrumentation.runOnMainSync {
            val host = host()
            try {
                val page = host.childFragmentManager.fragments.filterIsInstance<ThemeListFragment>().single()
                val entries = page.requireView().allViews.toList()
                assertEquals(1, entries.count { it.id == R.id.candidate_bar_background })
                val toggles = entries.filterIsInstance<SwitchCompat>().filter { it.id == R.id.candidate_bar_blur }
                assertEquals(if (Build.VERSION.SDK_INT >= 31) 1 else 0, toggles.size)
                toggles.singleOrNull()?.let {
                    assertEquals(CandidateBarBackgroundStore.blurEnabled(page.requireContext()), it.isChecked)
                }
            } finally {
                host.navController.popBackStack()
                host.childFragmentManager.executePendingTransactions()
            }
        }
    }
}
