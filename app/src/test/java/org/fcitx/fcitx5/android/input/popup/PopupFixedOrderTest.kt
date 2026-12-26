package org.fcitx.fcitx5.android.input.popup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class PopupFixedOrderTest {
    private val presetClass = Class.forName("org.fcitx.fcitx5.android.input.popup.PopupPresetKt")
    @Suppress("UNCHECKED_CAST")
    private fun keys(label: String): Array<String> =
        (presetClass.getMethod("getPopupPreset").invoke(null) as Map<String, Array<String>>).getValue(label)
    private fun focus(keys: Array<String>): Int? =
        presetClass.getMethod("fixedPopupFocusColumn", Array<String>::class.java).invoke(null, keys) as Int?

    @Test fun digitKeepsFocusAndLettersReadLeftToRightAtBothEdges() {
        val isDigitPanel = presetClass.getMethod("digitLetterPopup", Array<String>::class.java)
        val orderFor = presetClass.getMethod("digitLetterOrder", Integer.TYPE, Integer.TYPE)
        for (group in listOf("2abc", "7pqrs", "9wxyz")) {
            val keys = group.map(Char::toString).toTypedArray()
            assertTrue(isDigitPanel.invoke(null, keys) as Boolean)
            for (column in keys.indices) {
                val order = orderFor.invoke(null, keys.size, column) as IntArray
                assertEquals(0, order[column])
                assertEquals(group.drop(1), order.filterNot { it == 0 }.joinToString("") { keys[it] })
            }
        }
        assertFalse(isDigitPanel.invoke(null, arrayOf("0", "1")) as Boolean)
        assertFalse(isDigitPanel.invoke(null, keys("a")) as Boolean)
    }

    @Test fun wordMenuKeepsZeroThenOne() {
        assertEquals(0, focus(arrayOf("0", "1")))
    }

    @Test fun fMenuKeepsVisualOrderAndDefaultsToMinus() {
        val keys = keys("f")
        assertArrayEquals(arrayOf("—", "-", "￫", "F"), keys)
        assertEquals(1, focus(keys))
        assertEquals("-", keys[requireNotNull(focus(keys))])
    }

    @Test fun existingQuoteMenuAndAdaptiveMenusKeepTheirBehavior() {
        assertEquals(1, focus(keys("c")))
        assertNull(focus(keys("a")))
    }

    @Test fun mAndShiftMPlaceEnumerationCommaUnderTheFinger() {
        val usesLiteral = presetClass.getMethod("popupUsesLiteralCommit", String::class.java)
        for ((label, alternate) in listOf("m" to "M", "M" to "m")) {
            val items = keys(label)
            assertArrayEquals(arrayOf("、", "…", alternate), items)
            assertNull(focus(items)) // adaptive menus focus item zero at either edge
            assertTrue(usesLiteral.invoke(null, items[0]) as Boolean)
            assertTrue(usesLiteral.invoke(null, items[1]) as Boolean)
        }
    }

    @Test fun fSymbolsUseLiteralOutputWithoutChangingMinusOrLetter() {
        val usesLiteral = presetClass.getMethod("popupUsesLiteralCommit", String::class.java)
        assertTrue(usesLiteral.invoke(null, "—") as Boolean)
        assertTrue(usesLiteral.invoke(null, "￫") as Boolean)
        assertFalse(usesLiteral.invoke(null, "-") as Boolean)
        assertFalse(usesLiteral.invoke(null, "F") as Boolean)
    }

    /** 用户指定：底行 ` ‘ ’ ‘’，顶行 ż ž ź Z；‘’ 必须走字面提交，才能把光标放进引号内。 */
    @Test fun zMenuKeepsFourByTwoLayoutAndLiteralQuotePair() {
        val keys = keys("z")
        assertArrayEquals(arrayOf("`", "‘", "’", "‘’", "ż", "ž", "ź", "Z"), keys)
        assertEquals(1, focus(keys))
        assertEquals("‘", keys[requireNotNull(focus(keys))])
        assertArrayEquals(keys, keys("Z"))
        val usesLiteral = presetClass.getMethod("popupUsesLiteralCommit", String::class.java)
        assertTrue(usesLiteral.invoke(null, "‘’") as Boolean)
        assertFalse(usesLiteral.invoke(null, "‘") as Boolean)
        assertFalse(usesLiteral.invoke(null, "’") as Boolean)
    }

    /** 用户指定：× : ; X 一行四列，默认停在 X 键的备用字符 ":"。 */
    @Test fun xMenuKeepsLiteralOrderAndDefaultsToColon() {
        val keys = keys("x")
        assertArrayEquals(arrayOf("×", ":", ";", "X"), keys)
        assertEquals(1, focus(keys))
        assertEquals(":", keys[requireNotNull(focus(keys))])
        assertArrayEquals(keys, keys("X"))
    }
}
