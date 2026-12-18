// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.os.Build
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import eightbitlab.com.blurview.BlurView
import eightbitlab.com.blurview.BlurTarget
import com.google.android.material.card.MaterialCardView
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.SettingsPreferenceCorners
import org.fcitx.fcitx5.android.ui.main.settings.ComponentManagementFragment
import org.fcitx.fcitx5.android.ui.main.settings.HandwritingModelsFragment
import org.fcitx.fcitx5.android.ui.main.settings.VoiceModelsFragment
import org.fcitx.fcitx5.android.ui.main.settings.SuggestionsFragment
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Device-only: checks that multiple settings destinations retain their own blur surface after recreation. */
class SettingsBlurFragmentTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Suppress("RestrictedApi")
    @Test fun titleOnlyRowsJoinTheirNeighborsButStopAtCategories() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = activityRule.activity
            val screen = PreferenceManager(context).createPreferenceScreen(context)
            screen.addPreference(Preference(context).apply { title = "A" })
            screen.addPreference(Preference(context).apply { title = "B" })
            screen.addPreference(Preference(context).apply { title = "C"; summary = "detail" })
            screen.addPreference(PreferenceCategory(context).apply { title = "D" })
            screen.addPreference(Preference(context).apply { title = "E" })
            val adapter = PreferenceGroupAdapter(screen)
            val corners = SettingsPreferenceCorners(1f)
            val top = SettingsPreferenceCorners.TOP_JOINED
            val bottom = SettingsPreferenceCorners.BOTTOM_JOINED
            assertEquals(listOf(bottom, top or bottom, top, 0, 0),
                (0 until adapter.itemCount).map { corners.joinedEdges(adapter, it) })
        }
    }

    @Test fun everySettingsAccentHasAnOpaqueSurfaceAndReadableText() {
        for (theme in ThemeManager.BuiltinThemes) for (dark in listOf(false, true)) {
            val palette = SettingsPalette.resolve(theme, dark)
            assertEquals(theme.name, 255, Color.alpha(palette.surface))
            val tone = palette.menuTone(palette.accent, palette.surface)
            assertEquals(theme.name, palette.accent, tone)
            assertTrue(theme.name, androidx.core.graphics.ColorUtils.calculateContrast(
                palette.accent, palette.surface) >= 4.5)
        }
    }

    @Test fun homeKeepsElevenDestinationsInTheApprovedGroups() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val host = activity.supportFragmentManager.fragments
                .filterIsInstance<androidx.navigation.fragment.NavHostFragment>().single()
            val home = host.childFragmentManager.primaryNavigationFragment as MainFragment
            val groups = mapOf(
                "input" to listOf("home_language", "home_correction", "home_dictionary"),
                "personal" to listOf("home_theme", "home_keyboard", "emoji"),
                "tools" to listOf("home_translation", "home_clipboard", "home_nearby"),
                "data" to listOf("backup_restore", "about")
            )
            for ((key, ids) in groups) {
                val group = requireNotNull(home.findPreference<PreferenceCategory>(key))
                assertEquals(ids, (0 until group.preferenceCount).map { group.getPreference(it).key })
                for (id in ids) {
                    val row = requireNotNull(home.findPreference<Preference>(id))
                    assertEquals(org.fcitx.fcitx5.android.R.layout.home_menu_row, row.layoutResource)
                    assertEquals(0, row.widgetLayoutResource)
                }
            }
            assertTrue(home.findPreference<Preference>("home_masthead") is HomeMasthead)
            assertEquals(View.GONE, activity.findViewById<View>(org.fcitx.fcitx5.android.R.id.toolbar).visibility)
        }
    }

    @Test fun previewDoesNotInsetTheKeyboardInsideAWhiteFrame() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val preview = activity.layoutInflater.inflate(
                org.fcitx.fcitx5.android.R.layout.v2_preview, FrameLayout(activity), false)
            assertEquals(0, preview.paddingLeft + preview.paddingRight + preview.paddingTop + preview.paddingBottom)
            val label = TextView(activity).currentTextColor
            val surface = activity.getColor(org.fcitx.fcitx5.android.R.color.settings_background)
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(label, surface) >= 4.5)
        }
    }

    @Test fun suggestionsPageKeepsRowsOutsideBackdropAndPausesBlur() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            parent.addView(container)
            val manager = activity.supportFragmentManager
            val page = SuggestionsFragment()
            try {
                manager.beginTransaction().add(container.id, page).commitNow()
                val root = page.requireView() as SettingsBlurRoot
                val target = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurTarget>().single()
                val blur = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurView>().single()
                val content = (0 until root.childCount).map(root::getChildAt).first { it !== target && it !== blur }
                val list = requireNotNull(page.listView) {
                    "Suggestions page must contain the preference list"
                }
                assertEquals("Backdrop contains only its own painting layer", 1, target.childCount)
                assertTrue("The suggestions list remains a foreground sibling", content.parent === root)
                assertTrue("Suggestions page renders its preference rows", (list.adapter?.itemCount ?: 0) > 0)
                assertTrue("Rows use the shared glass decoration", list.itemDecorationCount >= 1)
                assertEquals(View.VISIBLE, blur.visibility)
                manager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.STARTED).commitNow()
                assertEquals(View.GONE, blur.visibility)
                manager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.RESUMED).commitNow()
                assertEquals(View.VISIBLE, blur.visibility)
            } finally {
                manager.beginTransaction().remove(page).commitNowAllowingStateLoss()
                parent.removeView(container)
            }
        }
    }

    @Test fun scrollCardsStayOutsideSampledBackdropAndStopWhenPaused() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            repeat(2) { index ->
                body.addView(MaterialCardView(activity).apply {
                    addView(TextView(activity).apply { text = "测试 $index" })
                }, LinearLayout.LayoutParams(600, 800))
            }
            val scroll = ScrollView(activity).apply { addView(body) }
            val root = SettingsBlurRoot(activity, scroll, body, cardRadiusDp = 18f)
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            parent.addView(root)
            try {
                root.setHostActive(true)
                root.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 600, 800)
                val target = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurTarget>().single()
                val blur = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurView>().single()
                assertEquals("Only the background is sampled", 1, target.childCount)
                assertTrue("Tutorial text must remain outside the sampled target", scroll.parent === root)
                assertEquals(View.VISIBLE, blur.visibility)
                scroll.scrollTo(0, 500)
                assertTrue("Tutorial remains scrollable", scroll.scrollY > 0)
                root.setHostActive(false)
                assertEquals(View.GONE, blur.visibility)
            } finally {
                parent.removeView(root)
            }
        }
    }

    @Test fun inactivePagerPageStopsBackdropBlurUntilResumed() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            parent.addView(container)
            val manager = activity.supportFragmentManager
            val page = VoiceModelsFragment()
            try {
                manager.beginTransaction().add(container.id, page).commitNow()
                val root = page.requireView() as SettingsBlurRoot
                val blur = (0 until root.childCount).map(root::getChildAt).filterIsInstance<BlurView>().single()
                assertEquals(View.VISIBLE, blur.visibility)
                // ViewPager2 keeps non-selected fragments STARTED but not RESUMED.
                manager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.STARTED).commitNow()
                assertEquals(View.GONE, blur.visibility)
                manager.beginTransaction().setMaxLifecycle(page, Lifecycle.State.RESUMED).commitNow()
                assertEquals(View.VISIBLE, blur.visibility)
            } finally {
                manager.beginTransaction().remove(page).commitNow()
                parent.removeView(container)
            }
        }
    }

    @Test fun settingsPagesUseIndependentBlurRootsAcrossViewRecreation() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val parent = activity.findViewById<ViewGroup>(android.R.id.content)
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            parent.addView(container)
            val manager = activity.supportFragmentManager
            try {
                val pages: List<Fragment> = listOf(ComponentManagementFragment(), HandwritingModelsFragment(),
                    VoiceModelsFragment())
                for (page in pages) {
                    manager.beginTransaction().replace(container.id, page).commitNow()
                    assertTrue("${page.javaClass.simpleName} has no blur root", page.requireView() is SettingsBlurRoot)
                    manager.beginTransaction().detach(page).commitNow()
                    manager.beginTransaction().attach(page).commitNow()
                    assertTrue("${page.javaClass.simpleName} lost blur root", page.requireView() is SettingsBlurRoot)
                }
            } finally {
                manager.fragments.filter { it.id == container.id }.forEach { manager.beginTransaction().remove(it).commitNow() }
                parent.removeView(container)
            }
        }
    }
}
