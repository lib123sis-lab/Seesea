// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.junit.Assert.*
import org.junit.Test

class CandidateWordPopupInstrumentedTest {
    @Test fun everyPaletteKeepsBothActionsReadable() {
        val test = InstrumentationRegistry.getInstrumentation()
        test.runOnMainSync {
            val view = View(test.targetContext)
            val themes = ThemeManager.getAllThemes()
            assertTrue(themes.any { it.isDark } && themes.any { !it.isDark })
            for (theme in themes) {
                val actions = mutableListOf<Boolean>()
                val menu = CandidateWordPopup.create(view, theme, true) { actions.add(it) }
                val content = menu.contentView as LinearLayout
                val surface = (content.background as GradientDrawable).color!!.defaultColor
                assertEquals(255, Color.alpha(surface))
                assertEquals(2, content.childCount)
                for (i in 0..1) {
                    val row = content.getChildAt(i) as TextView
                    assertTrue(theme.name, ColorUtils.calculateContrast(row.currentTextColor, surface) >= 4.5)
                    assertTrue(row.text.isNotBlank())
                    row.performClick()
                }
                assertEquals(listOf(false, true), actions)
            }
            android.util.Log.i("CandidateWordTest", "palettes=" + themes.size)
        }
    }

    @Test fun pinAgainIsIdempotentAndForgetClearsEveryReading() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "candidate-popup-test-" + System.nanoTime()
        val isolated = object : ContextWrapper(base) {
            override fun getSharedPreferences(ignored: String, mode: Int) = base.getSharedPreferences(name, mode)
        }
        try {
            PinnedCandidates.pinFirst(isolated, "ni hao", "你好")
            PinnedCandidates.pinFirst(isolated, "ni'hao", "拟好")
            PinnedCandidates.pinFirst(isolated, "NIHAO", "你好")
            PinnedCandidates.pinFirst(isolated, "nihao", "你好")
            PinnedCandidates.pinFirst(isolated, "64426", "你好")
            assertEquals(listOf("你好", "拟好"), PinnedCandidates.snapshot(isolated)["nihao"])
            assertEquals(listOf("你好"), PinnedCandidates.words(isolated, "64426"))
            PinnedCandidates.forget(isolated, "你好")
            assertEquals(mapOf("nihao" to listOf("拟好")), PinnedCandidates.snapshot(isolated))
            assertTrue(PinnedCandidates.unpin(isolated, "nihao", "拟好"))
            assertTrue(PinnedCandidates.snapshot(isolated).isEmpty())
        } finally {
            base.deleteSharedPreferences(name)
        }
    }
}
