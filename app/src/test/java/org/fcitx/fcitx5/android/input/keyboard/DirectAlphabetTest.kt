// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keyboard.DirectAlphabet
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.junit.Assert.*
import org.junit.Test

class DirectAlphabetTest {
    @Test fun chineseInputMethodsPrecedeForeignLayouts() {
        assertEquals(listOf("sp_xiaohe", "sp_ziranma", "sp_ms", "wubi", "stroke", "ja", "ko", "fr", "de", "ru"),
            KeyboardMode.compatible.filterNot { it.defaultEnabled }.map { it.id })
    }

    @Test fun allLettersHaveBindingsAndRequireOptIn() {
        for (mode in KeyboardMode.entries.filter { it.direct && !it.localCode }) {
            val (rows, alt) = DirectAlphabet.keys(mode)
            assertFalse(mode.defaultEnabled)
            assertEquals(3, rows.size)
            assertEquals(rows.sumOf { it.length }, alt.size)
            assertEquals(rows.joinToString("").toSet(), alt.keys)
            val alphabet = (alt.keys + alt.values).map { it.lowercaseChar() }
            val sample = when (mode) {
                KeyboardMode.French -> "françaisoùêtesvousœuf"
                KeyboardMode.German -> "größefüräpfel"
                else -> "съешьещёэтихмягкихфранцузскихбулок"
            }
            assertTrue(sample.all { it in alphabet })
        }
    }
}
