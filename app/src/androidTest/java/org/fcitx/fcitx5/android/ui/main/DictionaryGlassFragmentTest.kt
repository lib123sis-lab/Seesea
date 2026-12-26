// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.fragment.app.commitNow
import androidx.navigation.fragment.NavHostFragment
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import eightbitlab.com.blurview.BlurTarget
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.settings.PinyinDictionaryFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Device-only checks. No dictionary import, deletion, or modification is performed. */
class DictionaryGlassFragmentTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun dictionaryListRemainsForegroundWhenItsViewIsRecreated() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val host = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
            val manager = host.childFragmentManager
            host.navController.navigate(SettingsRoute.PinyinDict())
            manager.executePendingTransactions()
            val page = manager.fragments.filterIsInstance<PinyinDictionaryFragment>().single()
            val glass = ThemeManager.prefs.glassEnabled
            val preferenceWasPresent = glass.sharedPreferences.contains(glass.key)
            val originalValue = glass.getValue()
            try {
                val first = page.requireView() as SettingsBlurRoot
                val target = (0 until first.childCount).map(first::getChildAt).filterIsInstance<BlurTarget>().single()
                val content = (0 until first.childCount).map(first::getChildAt).filterIsInstance<CoordinatorLayout>().single()
                assertEquals("Only the backdrop is sampled", 1, target.childCount)
                assertSame("Dictionary controls remain outside the sampled target", first, content.parent)
                assertNull("Glass must reveal the sampled backdrop", content.background)
                glass.setValue(false)
                page.refreshGlassSurface()
                assertNotNull("Turning glass off restores the list's original background", content.background)
                glass.setValue(true)
                page.refreshGlassSurface()
                assertNull("Turning glass on reveals the sampled backdrop again", content.background)
                val list = (0 until content.childCount).map(content::getChildAt).filterIsInstance<RecyclerView>().single()
                val decorationCount = list.itemDecorationCount
                page.refreshGlassSurface()
                page.refreshGlassSurface()
                assertEquals("Repeated refresh must not stack glass decorations", decorationCount, list.itemDecorationCount)
                assertTrue("The functional dictionary adapter remains attached", list.adapter != null)
                manager.commitNow { detach(page) }
                assertTrue("Old surface releases the retained list root", content.parent == null)
                assertNotNull("Detaching restores the list's original background", content.background)
                manager.commitNow { attach(page) }
                val second = page.requireView() as SettingsBlurRoot
                assertNotSame(first, second)
                assertSame("The same list and its actions are reused safely", second, content.parent)
                assertNull("Re-entry reveals the sampled backdrop", content.background)
                assertSame(list, (0 until content.childCount).map(content::getChildAt).filterIsInstance<RecyclerView>().single())
                assertEquals("Re-entry must not stack glass decorations", decorationCount, list.itemDecorationCount)
            } finally {
                if (preferenceWasPresent) glass.setValue(originalValue)
                else glass.sharedPreferences.edit().remove(glass.key).apply()
                host.navController.popBackStack()
                manager.executePendingTransactions()
            }
        }
    }
}
