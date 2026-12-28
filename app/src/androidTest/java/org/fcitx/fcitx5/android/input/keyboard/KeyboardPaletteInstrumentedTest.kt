// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.graphics.Color
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.widget.TextView
import androidx.core.view.allViews
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.junit.Assert.*
import org.junit.Test

class KeyboardPaletteInstrumentedTest {
    // Test-only names keep these checks independent of the device's saved theme settings.
    private val light = ThemePreset.MaterialLight.copy(name = "test-rail-light")
    private val dark = ThemePreset.MaterialDark.copy(name = "test-rail-dark")

    @Test fun nineKeySelectionRepaintsWithoutReplacingTouchTargets() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val theme = Theme.Runtime(light)
            val rail = NineKeySideColumn(runner.targetContext, theme, {}, {}, {}, {}, {}, {})
            var picked = ""
            rail.showSyllableCandidates(listOf("ni", "mi"), "ni") { picked = it }
            val active = rail.getChildAt(0)
            val other = rail.getChildAt(1)
            assertTrue(active.isSelected)
            assertNull(active.background)
            theme.update(dark, Color.WHITE)
            val selectedFace = active.background
            assertNotNull(selectedFace)
            assertNull(other.background)
            theme.update(dark, Color.WHITE)
            assertSame(selectedFace, active.background)
            theme.update(light, Color.BLACK)
            assertNotSame(selectedFace, active.background)
            theme.update(dark)
            assertNull(active.background)
            assertTrue(active.isSelected)
            assertSame(active, rail.getChildAt(0))
            assertTrue(other.performClick())
            assertEquals("mi", picked)
        }
    }

    @Test fun expandedSyllablesAndFilterFollowPaletteWithoutLosingFocus() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val context = runner.targetContext
            val theme = Theme.Runtime(light)
            val layout = ExpandedCandidateLayout(context, theme)
            var picked = ""
            layout.showSegments("nihao", listOf(0..1, 2..4), 0) {}
            layout.showSyllableAlternatives(listOf("ni", "mi"), "ni") { picked = it }
            layout.setSingleCharFilterActive(true)
            val active = layout.leftColumn.getChildAt(0) as TextView
            val filter = layout.allViews.filterIsInstance<TextView>().single {
                it.text.toString() == context.getString(R.string.i18n_input_candidate_group_single)
            }
            val segment = (layout.header.text as Spanned).getSpans(0, 1, ClickableSpan::class.java).single()
            fun checkPalette(expectedFill: Int) {
                val paint = TextPaint()
                segment.updateDrawState(paint)
                assertEquals(expectedFill, paint.bgColor)
                assertEquals(active.currentTextColor, paint.color)
                assertSame(active, layout.leftColumn.getChildAt(0))
                assertTrue(active.isSelected)
                assertTrue(filter.isSelected)
                assertEquals(theme.accentKeyTextColor, filter.currentTextColor)
            }
            theme.update(dark, Color.WHITE)
            checkPalette(Color.WHITE)
            theme.update(light, Color.BLACK)
            checkPalette(Color.BLACK)
            theme.update(dark)
            checkPalette(Color.TRANSPARENT)
            assertNull(active.background)
            assertTrue(layout.leftColumn.getChildAt(1).performClick())
            assertEquals("mi", picked)
        }
    }
}
