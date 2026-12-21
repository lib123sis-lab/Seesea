// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.animation.AnimatorInflater
import android.animation.AnimatorSet
import android.view.animation.AnimationUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Assert.assertSame
import androidx.preference.Preference

class SettingsMotionTest {
    @Test fun homeEntryAddsHalfASecondWithoutDelayingTheTap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val normal = AnimatorInflater.loadAnimator(context, R.animator.settings_enter) as AnimatorSet
        val home = AnimatorInflater.loadAnimator(context, R.animator.settings_home_enter) as AnimatorSet
        assertEquals(2, home.childAnimations.size)
        for (anim in home.childAnimations) {
            assertEquals(0L, anim.startDelay)
            assertEquals(normal.childAnimations.first().duration + 500L, anim.duration)
            val curve = requireNotNull(anim.interpolator)
            org.junit.Assert.assertTrue(curve.getInterpolation(.1f) < .1f)
            org.junit.Assert.assertTrue(curve.getInterpolation(.8f) > .94f)
        }
    }

    @Test fun repeatedTapsOnOutgoingViewPushOnlyOneDestination() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val activity = runner.startActivitySync(android.content.Intent(runner.targetContext,
            MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            runner.waitForIdleSync()
            runner.runOnMainSync {
                val host = activity.supportFragmentManager.fragments
                    .filterIsInstance<androidx.navigation.fragment.NavHostFragment>().single()
                val home = host.childFragmentManager.primaryNavigationFragment as MainFragment
                fun tap(key: String) {
                    val row = requireNotNull(home.findPreference<Preference>(key))
                    requireNotNull(row.onPreferenceClickListener).onPreferenceClick(row)
                }
                val nav = host.navController
                val start = requireNotNull(nav.currentBackStackEntry)
                tap("home_correction")
                val first = requireNotNull(nav.currentBackStackEntry)
                assertSame(start, nav.previousBackStackEntry)
                tap("home_correction")
                tap("home_clipboard")
                assertSame(first, nav.currentBackStackEntry)
                nav.popBackStack()
                assertSame(start, nav.currentBackStackEntry)
            }
        } finally {
            runner.runOnMainSync { activity.finish() }
        }
    }

    @Test fun pageEntryKeepsSheetDurationWithProgressiveSettling() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val entry = AnimatorInflater.loadAnimator(context, R.animator.settings_enter) as AnimatorSet
        val sheet = AnimationUtils.loadAnimation(context, com.google.android.material.R.anim.m3_bottom_sheet_slide_in)
        val easing = AnimationUtils.loadInterpolator(context, R.interpolator.settings_settle)
        // Avoid a jump on the first frames and a hard stop near the end.
        org.junit.Assert.assertTrue(easing.getInterpolation(.1f) < .08f)
        org.junit.Assert.assertTrue(easing.getInterpolation(.8f) > .94f)
        assertEquals(2, entry.childAnimations.size)
        for (anim in entry.childAnimations) {
            assertEquals(sheet.duration, anim.duration)
            for (i in 0..10) {
                val progress = i / 10f
                assertEquals(easing.getInterpolation(progress),
                    requireNotNull(anim.interpolator).getInterpolation(progress), .001f)
            }
        }
    }
}
