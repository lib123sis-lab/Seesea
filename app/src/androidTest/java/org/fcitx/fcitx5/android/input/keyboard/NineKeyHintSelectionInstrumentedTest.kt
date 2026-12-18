// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.widget.TextView
import androidx.core.view.allViews
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.junit.Assert.*
import org.junit.Test

class NineKeyHintSelectionInstrumentedTest {
    @Test fun filteringKeepsTargetsStableAndDetachedHintsCannotChangeTheFilter() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val column = NineKeySideColumn(context, ThemeManager.activeTheme, {}, {}, {}, {}, {}, {})
            val choices = listOf("zdz", "yfy", "xdx").map { NineKeySideSegmentation(it, 0, it, 0) }
            val taps = mutableListOf<String>()
            column.onInitialsSelected = {
                taps.add(it)
                column.showInitialsHints(column.visibleInitials, selectedInitials = it)
            }
            column.showInitialsHints(choices)
            val second = column.getChildAt(1)
            second.performClick()
            assertSame(second, column.getChildAt(1))
            assertTrue(second.isSelected)
            column.getChildAt(0).performClick()
            assertFalse(second.isSelected)
            assertEquals(choices, column.visibleInitials)
            column.showLetters('3')
            second.performClick()
            assertTrue(column.visibleInitials.isEmpty())
            assertEquals(listOf("yfy", "zdz"), taps)
        }
    }

    @Test fun realSegmentationFallbackAndSyntheticInitialsUseTheirOwnCallbacks() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            var selected = -1
            var initials: String? = null
            val column = NineKeySideColumn(context, ThemeManager.activeTheme, {}, {},
                { selected = it }, {}, {}, {})
            column.onInitialsSelected = { initials = it }
            val rows = listOf(
                NineKeySideSegmentation("du", 4, "d", 0),
                NineKeySideSegmentation("fu", 7, "f", 0),
            )
            fun click(text: String) {
                val item = column.allViews.filterIsInstance<TextView>().first { it.text.toString() == text }
                assertTrue(item.performClick())
            }
            column.showInitialsHints(rows, selectableSegmentations = true)
            click("fu")
            assertEquals(1, selected)
            assertNull(initials)
            selected = -1
            column.showInitialsHints(rows)
            click("fu")
            assertEquals(-1, selected)
            assertEquals("f", initials)
        }
    }

    @Test fun singleDigitLetterTapsReachTheLetterCallbackAndStaleViewsAreIgnored() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val selected = mutableListOf<Char>()
            val column = NineKeySideColumn(context, ThemeManager.activeTheme, {}, {},
                {}, { selected.add(it) }, {}, {})
            column.onInitialsSelected = { fail("Single keys must use the letter filter") }
            column.showLetters('2')
            val b = column.getChildAt(1)
            b.performClick()
            b.performClick()
            column.showLetters('3')
            b.performClick()
            column.getChildAt(0).performClick()
            assertEquals(listOf('b', 'b', 'd'), selected)
        }
    }
}
