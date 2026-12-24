/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.picker.PickerData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow

class NumberRowSymbolsTest {
    @Test fun numberRowInheritsLetterKeySurfacesAndKeepsDigitActions() {
        val row = NumberRow.Layout.single()
        assertEquals(10, row.size)
        row.forEachIndexed { i, key ->
            val digit = "1234567890"[i]
            val appearance = key.appearance as KeyDef.Appearance.Text
            assertEquals(digit.toString(), appearance.displayText)
            assertTrue(appearance.margin)
            assertEquals(KeyDef.Appearance.Border.Default, appearance.border)
            val press = key.behaviors.filterIsInstance<KeyDef.Behavior.Press>().single()
            assertEquals(KeyAction.SymAction(org.fcitx.fcitx5.android.core.KeySym(digit.code)), press.action)
            assertEquals(2, key.popup?.size)
        }
    }

    /** Independent copy of the contract: 1→! … 0→). */
    private val expected = listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")")

    /** The same row, but extracted straight from the ?123 page instead of the mapping. */
    private fun symbolPageRow(): List<String> =
        PickerData.Symbol.first().second.toList().drop(10).take(10)

    @Test
    fun everyDigitHasItsSymbol() {
        "1234567890".forEachIndexed { index, digit ->
            assertEquals(
                "digit $digit should map to ${expected[index]}",
                expected[index],
                NumberRowSymbols.symbolFor(digit)
            )
        }
    }

    @Test
    fun nonDigitsHaveNoSymbol() {
        listOf('a', 'A', '!', '@', ' ', '\n', '，').forEach {
            assertNull("'$it' is not a digit", NumberRowSymbols.symbolFor(it))
        }
    }

    @Test
    fun mappingMatchesSymbolPageRow() {
        val row = symbolPageRow()
        assertEquals("symbol page row changed unexpectedly", expected, row)
        assertTrue(NumberRowSymbols.isConsistentWith(row))
    }

    @Test
    fun inconsistentSymbolPageRowIsDetected() {
        val row = symbolPageRow().toMutableList()
        val first = row[0]
        row[0] = row[1]
        row[1] = first
        assertFalse(NumberRowSymbols.isConsistentWith(row))
    }

    @Test
    fun wrongSizeSymbolPageRowIsDetected() {
        assertFalse(NumberRowSymbols.isConsistentWith(symbolPageRow().dropLast(1)))
        assertFalse(NumberRowSymbols.isConsistentWith(symbolPageRow() + ")"))
        assertFalse(NumberRowSymbols.isConsistentWith(emptyList()))
    }

    @Test
    fun symbolsAreUnique() {
        val symbols = "1234567890".mapNotNull { NumberRowSymbols.symbolFor(it) }
        assertEquals(10, symbols.size)
        assertEquals(10, symbols.toSet().size)
    }

    @Test
    fun symbolPageRowHasOneSymbolPerDigit() {
        assertEquals(10, NumberRowSymbols.symbolPageRow().size)
        assertEquals(expected, NumberRowSymbols.symbolPageRow())
    }
}
