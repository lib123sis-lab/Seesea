// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class NineKeyReadingSelectionTest {
    @Test fun explicitSyllableCanUseSecondaryPronunciationAndRejectHiddenExtras() {
        val result = NineKeyReadingSelection.filter(
            "38", listOf("du"), listOf("夫", "读", "独", "未知"), { null }, { "fu" }
        ) {
            assertEquals("du", it)
            NineKeyReadingSelection.Characters(
                setOf("读", "度", "独", "毒"), listOf("度", "夫", "毒", "读", "度"), setOf("毒")
            )
        }
        assertEquals(listOf("度", "读", "独"), result)
    }

    @Test fun coldSyllableTableUsesPrimaryReadingAndCapsExtraCharacters() {
        val chars = "读度独毒杜堵都肚渡赌".map { it.toString() }
        val result = NineKeyReadingSelection.filter("38", listOf("du"), listOf("赌"), { null }, { "du" }) {
            NineKeyReadingSelection.Characters(null, chars, emptySet())
        }
        assertEquals(chars.take(8) + "赌", result)
    }

    @Test fun multiSyllableChoiceSkipsCharacterTablesAndKeepsUnknownOnlyAsFallback() {
        fun select(words: List<String>) = NineKeyReadingSelection.filter(
            "42622", listOf("gan", "ba"), words,
            mapOf("干巴" to "gan'ba", "好吧" to "hao ba", "干" to "gan")::get, { error("no single character") }
        ) { error("no extra characters for multi-syllable input") }

        assertEquals(listOf("干巴"), select(listOf("未知", "好吧", "干巴", "干", "干巴")))
        assertEquals(listOf("未知"), select(listOf("好吧", "未知", "干")))
    }
}
