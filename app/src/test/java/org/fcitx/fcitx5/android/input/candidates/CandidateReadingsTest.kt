// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateReadingsTest {
    private companion object {
        val file = listOf("src/main/assets", "app/src/main/assets")
            .map { File(it, CandidateReadings.ASSET) }.first { it.isFile }
        val table by lazy { file.bufferedReader().useLines(::CandidateReadingTable) }
    }

    @Test
    fun everyShippedCharacterHasAReadingIncludingSupplementaryRows() {
        file.forEachLine { line ->
            val glyph = line.substringBefore('\t')
            assertTrue(glyph, table.of(glyph).single().isNotEmpty())
        }
    }

    @Test
    fun shippedTablePreservesToneMarksAndUmlauts() {
        assertEquals(listOf("nǐ", "hǎo", "běi", "jīng"), table.of("你好北京"))
        assertEquals(listOf("wǒ", "ài", "nǐ"), table.of("我爱你"))
        assertEquals(listOf("nǚ", "lǜ", "líng", "zhòu"), table.of("女绿〇㑇"))
        assertEquals(listOf("zhōng", "guó", "shū", "rù", "fǎ"), table.of("中國輸入法"))
    }

    @Test
    fun adjacentWordsResolveDifferentReadingsOfTheSameCharacter() {
        assertEquals(listOf("chóng", "qìng", "zhòng", "yào"), table.of("重庆重要"))
        assertEquals(listOf("yín", "háng", "xíng", "zǒu"), table.of("銀行行走"))
        assertEquals(listOf("yīn", "yuè", "kuài", "lè"), table.of("音樂快樂"))
        assertEquals(listOf("cháng", "chéng", "zhǎng", "dà"), table.of("长城长大"))
        assertEquals(listOf("chóng", "qìng", "yín", "háng", "háng", "zhǎng"), table.of("重慶銀行行長"))
        assertEquals(listOf("wǒ", "men", "jué", "de", "hǎo", "ma"), table.of("我们觉得好吗"))
    }

    @Test
    fun polyphoneRulesRespectAdjacentWordBoundaries() {
        assertEquals(listOf("lǚ", "xíng", "jiā"), table.of("旅行家"))
        assertEquals(listOf("wèi", "le", "jiě", "jué"), table.of("为了解决"))
        assertEquals(listOf("shuō", "míng", "le"), table.of("說明了"))
        assertEquals(listOf("lóng", "zhòng", "qìng", "zhù"), table.of("隆重庆祝"))
        assertEquals(listOf("zhù", "míng", "yuè", "qǔ"), table.of("著名乐曲"))
        assertEquals(listOf("xià", "mén", "dà", "xué"), table.of("廈門大學"))
        assertEquals(listOf("wǒ", "yǐ", "wéi", "nǐ"), table.of("我以为你"))
    }

    @Test
    fun mixedTextHasOneSlotPerCodePointIncludingUnknownAndSupplementaryCharacters() {
        assertEquals(listOf("", "zhōng", "", "ōu", "", "", "wén", ""), table.of("A中🙂𬉼\u0378·文9"))
        assertEquals(listOf("yín", "", "xíng"), table.of("银🚲行"))
        assertEquals(listOf("", "", ""), table.of("A1🍵"))
        assertEquals(emptyList<String>(), table.of(""))
    }

    @Test
    fun missingOrMalformedRowsNeverShiftFollowingReadings() {
        val sparse = CandidateReadingTable(sequenceOf("中\tzhōng", "坏行\thài", "\tbad", "文\t", "字\tzì"))
        assertEquals(listOf("zhōng", "", "", "", "zì"), sparse.of("中坏行文字"))
        assertEquals(listOf("", "", ""), CandidateReadingTable(emptySequence()).of("重慶嗎"))
    }
}
