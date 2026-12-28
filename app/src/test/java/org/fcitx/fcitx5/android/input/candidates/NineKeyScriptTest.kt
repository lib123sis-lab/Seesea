// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.fcitx.fcitx5.android.input.candidates.horizontal.*
import org.junit.Assert.*
import org.junit.Test

class NineKeyScriptTest {
    @Test fun localSourcesConvertWhileNativeTicketsAndLiteralContentKeepTheirSpelling() {
        for (index in listOf(-1, -100_000, LEARNED_INDEX_BASE, COMMON_INDEX_BASE, INITIAL_INDEX_BASE,
            VERIFIED_SENTENCE_PREFIX_INDEX, GENERATED_SENTENCE_INDEX_BASE, PHRASE_INDEX_BASE, SYLLABLE_INDEX_BASE)) {
            assertTrue("local ticket $index", NineKeyScript.needsConversion(index, false, false))
            assertFalse("literal ticket $index", NineKeyScript.needsConversion(index, false, true))
        }
        assertFalse(NineKeyScript.needsConversion(0, false, false))
        assertTrue(NineKeyScript.needsConversion(2, true, false))
        assertFalse(NineKeyScript.needsConversion(2, true, true))
        assertFalse(NineKeyScript.needsConversion(NineKeyLocalCandidates.PLACEHOLDER_INDEX, true, false))
    }

    @Test fun bundledTableConvertsEveryWordWithoutChangingLettersNumbersOrEmoji() {
        val table = File("src/main/assets", TraditionalTable.ASSET).useLines { TraditionalTable(it) }
        val raw = "中国输入法，学习汉字 Seesea 123 👌"
        val displayed = table.convert(raw)
        assertEquals("中國輸入法，學習漢字 Seesea 123 👌", displayed)
        assertEquals(displayed, table.convert(displayed))
        assertEquals("發", table.convert("发"))
    }
}
