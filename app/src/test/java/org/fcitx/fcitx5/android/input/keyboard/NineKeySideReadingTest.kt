// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.*
import org.junit.Test
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import java.io.File

class NineKeySideReadingTest {
    @Test fun backspaceInsideSecondSyllableKeepsOnlyFirstSelection() {
        val chosen = NineKeySideReading("64426", listOf("ni", "hao"), 1, "hao")
        val shorter = requireNotNull(chosen.afterBackspace("6442"))
        assertEquals("ni 42", shorter.preview)
        assertEquals("ni", shorter.afterBackspace("64")?.preview)
        assertNull(shorter.afterBackspace("6"))
        assertNull(chosen.afterBackspace("9532"))
    }

    @Test fun shortChoicesKeepTheTailAndRejectStaleOrWrongKeys() {
        val pick = NineKeySideReading("96348", listOf("wo", "diu"), 1, "di")
        assertTrue(pick.validFor("96348"))
        assertEquals("9634", pick.consumed)
        assertEquals("8", pick.remaining)
        assertEquals("wo di 8", pick.preview)
        assertEquals("48", pick.copy(choice = "e").remaining)
        assertEquals("8", pick.copy(choice = "ei").remaining)
        assertFalse(pick.copy(choice = "hao").validFor("96348"))
        assertFalse(pick.validFor("9634"))
        assertFalse(pick.copy(index = 3).validFor("96348"))
    }

    @Test fun changingTheLastSyllableRejectsUnknownAndPreviousReadings() {
        val rows = NineKeySideReading.matchingWords(
            listOf("ni", "han"), listOf("尼号", "你好", "你喊我"), mapOf("你喊" to "ni han"),
            listOf("你好", "你喊"), emptySet(),
        ) { mapOf("你好" to "ni hao", "你喊我" to "ni han wo")[it] }
        assertEquals(listOf("你喊", "你喊我"), rows)
    }

    @Test fun everydayFullReadingBeatsChainsOfInitialsInBothLayouts() {
        val index = File("src/main/assets/dictionaries/daily-vocabulary.tsv").useLines { CommonReadings.build(it) }
        for (code in listOf("96348", "wodiu")) {
            val result = index.lookup(code, false).merge(listOf("玄麦地黄汤", "绣毛丁香藤"), protectFirst = false)
            assertEquals("我丢", result.first())
            assertEquals(1, result.count { it == "我丢" })
            assertEquals("wo diu", index.readingOf("我丢", code))
        }
        assertTrue("我弟" in index.exactWords("9634"))
    }
}
