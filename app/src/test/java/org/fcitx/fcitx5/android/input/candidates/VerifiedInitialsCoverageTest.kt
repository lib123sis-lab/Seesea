// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class VerifiedInitialsCoverageTest {
    private companion object {
        val assets = File("src/main/assets")
        val lexicon by lazy { File(assets, "lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) } }
        val readings by lazy {
            CommonReadings.build(lexicon.rows.asSequence(),
                File(assets, "ninekey/initials-priority.txt").readLines(), lexicon.scores)
        }
        val packed by lazy {
            NineKeyFull.fromPacked(File(assets, "lexicon/full.slx").inputStream().use(PackedReadings::read), lexicon)
        }
        val abbreviations by lazy {
            val seed = File(assets, PinyinAbbrevIndex.ASSET_PATH).useLines { PinyinAbbrevIndex.parse(it) }
            PinyinAbbrevIndex.withDailyPhrases(seed, lexicon.rows.asSequence())
        }
    }

    @Test fun completeNegativePredicatesNeedAllThreeLetters() {
        assertEquals("打不出", readings.negativeComplement("dbc"))
        for (code in listOf("322", "db", "dba", "dbcu", "lbl", "qbq"))
            assertNull(code, readings.negativeComplement(code))
        assertTrue(ReadingContext.fitsComplement("打不出", "这个字dbc"))
        assertFalse(ReadingContext.fitsComplement("打不出", "他们全都"))
        val pair = listOf("那你", "纳尼")
        assertEquals("纳尼", ReadingContext.orderedPair("nani", pair, "他惊呼：“", null).first())
        assertEquals("那你", ReadingContext.orderedPair("nani", pair, "好的，", null).first())
        assertEquals("那你", ReadingContext.orderedPair("nani", pair, "他惊呼：“", "那你").first())
        assertEquals("那你", ReadingContext.orderedPair("nani", pair, null, null).first())
    }

    private fun verify(word: String, reading: String, code: String, digits: String, leaders: List<String>) {
        assertEquals(code, reading.split('\'').joinToString("") { it.take(1) })
        assertEquals(digits, NineKeyCandidateRules.encodeDigits(code))
        val full = reading.replace("'", "")
        val numeric = NineKeyCandidateRules.encodeDigits(full)
        assertEquals(1, abbreviations[code].orEmpty().count { it.word == word })
        assertTrue(word in packed.spelledWords(full, 32))
        assertEquals(1, packed.exactEntries(numeric).count { it.first == word && it.second == reading })
        assertTrue(word in packed.dailyShortWords(digits))
        assertEquals(code, readings.initialsOf(word, digits))
        assertTrue(word in readings.initialSelection(digits, code, emptySet()))
        assertFalse(word in readings.initialSelection(digits, code, setOf(word)))
        for (correct in listOf(false, true)) {
            for (spelling in listOf(full, numeric))
                assertTrue(spelling, word in readings.lookup(spelling, correct).exact)
            for (spelling in listOf(code, digits)) {
                val hits = readings.lookup(spelling, correct)
                assertTrue("$spelling $hits", word in hits.abbreviated)
                assertFalse(word in hits.priorityInitials)
                assertFalse(word in hits.excluding(setOf(word)).words)
                // A valid native result or personal choice must still lead a crowded page.
                val native = leaders + listOf("保留", "候选", "其它", "词语", "输入", "字词")
                val merged = hits.merge(native, protectFirst = true)
                assertEquals(native.first(), merged.first())
                assertTrue(merged.containsAll(native))
                assertEquals(1, merged.count { it == word })
                assertEquals(1, hits.merge(native + word, protectFirst = true).count { it == word })
            }
        }
    }

    @Test fun everydayInitialsCoexistWithRankedWords() {
        val existing = File(assets, "ninekey/initials-ranked.tsv").useLines { PinyinAbbrevIndex.parse(it) }
            .getValue("dbc").map { it.word }
        assertTrue(existing.containsAll(listOf("东北侧", "代表处", "第八次")))
        verify("打不出", "da'bu'chu", "dbc", "322", existing)
        assertTrue("多巴胺" in readings.initialSelection("322", "dba", emptySet()))
        assertFalse("打不出" in readings.initialSelection("322", "dba", emptySet()))
    }

    @Test fun literaryInitialsDoNotClaimAnUnrelatedPlace() {
        verify("布考斯基", "bu'kao'si'ji", "bksj", "2575", listOf("阿拉斯加", "阿辽什卡"))
        assertFalse(packed.canConfirmInitials("2575", "布考斯基"))
        assertEquals("阿拉斯加", packed.dailyShortWords("2575").first())
        assertFalse("布考斯基" in readings.initialSelection("2575", "alsj", emptySet()))
    }

    @Test fun scriptFallbackPreservesTheSameCharacters() {
        val table = File(assets, TraditionalTable.ASSET).useLines { TraditionalTable(it) }
        for (word in listOf("打不出", "布考斯基")) assertEquals(word, table.convert(word))
    }
}
