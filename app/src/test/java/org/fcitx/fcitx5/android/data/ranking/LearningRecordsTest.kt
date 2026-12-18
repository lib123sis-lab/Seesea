// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningRecordsTest {

    private fun entry(code: String, word: String, count: Double = 1.0, last: Long = 1_000L) =
        UserCandidateRanker.Entry(code, word, count, last)

    @Test
    fun layoutsAreClassifiedByCodeShape() {
        assertEquals(LearningRecords.Layout.ALPHABET, LearningRecords.layoutOf("xs"))
        assertEquals(LearningRecords.Layout.NINE_KEY, LearningRecords.layoutOf("97"))
        assertEquals(LearningRecords.Layout.OTHER, LearningRecords.layoutOf("x9"))
    }

    @Test
    fun statsCountBothPoolsAndSharedWords() {
        val rows = listOf(
            entry("xs", "喜欢", 2.0),
            entry("97", "喜欢", 3.0),
            entry("xs", "西", 1.0),
            entry("97", "就")
        )
        val stats = LearningRecords.stats(rows)
        assertEquals(2, stats.alphabetRows)
        assertEquals(2, stats.nineKeyRows)
        assertEquals(1, stats.sharedWords)
        assertEquals(4, stats.totalRows)
    }

    @Test
    fun aliasKeepsBothCodeSetsForOneWord() {
        val aliases = LearningRecords.aliases(listOf(
            entry("xs", "喜欢", 2.0),
            entry("97", "喜欢", 3.0),
            entry("xh", "喜欢", 1.0)
        ))
        assertEquals(1, aliases.size)
        assertEquals(listOf("xh", "xs"), aliases[0].alphabetCodes)
        assertEquals(listOf("97"), aliases[0].nineKeyCodes)
        assertEquals(6.0, aliases[0].count, 0.0001)
    }

    @Test
    fun mergeSumsCountsCapsAndKeepsNewestTimestamp() {
        val merged = LearningRecords.mergeSummed(
            listOf(entry("xs", "喜欢", 3.0, 100L)),
            listOf(entry("xs", "喜欢", 4.0, 200L))
        )
        assertEquals(1, merged.size)
        assertEquals(7.0, merged[0].count, 0.0001)
        assertEquals(200L, merged[0].lastUsedMs)
        val capped = LearningRecords.mergeSummed(
            listOf(entry("97", "好", 900.0)),
            listOf(entry("97", "好", 900.0))
        )
        assertEquals(LearningRecords.MAX_COUNT, capped[0].count, 0.0001)
    }

    @Test
    fun mergeKeepsDifferentLayoutsForTheSameWord() {
        val merged = LearningRecords.mergeSummed(
            listOf(entry("xs", "喜欢")),
            listOf(entry("97", "喜欢"))
        )
        assertEquals(2, merged.size)
        assertEquals(1, LearningRecords.aliases(merged).size)
    }

    @Test
    fun metaRoundTripKeepsSchemaAndStats() {
        val rows = listOf(entry("xs", "喜欢"), entry("97", "好"))
        val bytes = LearningRecords.metaJson(rows, 1234L, 1.1)
        val meta = LearningRecords.parseMeta(String(bytes, Charsets.UTF_8))
        assertNotNull(meta)
        assertEquals(LearningRecords.SCHEMA_VERSION, meta!!.schemaVersion)
        assertEquals(2, meta.rows)
        assertEquals(1, meta.alphabetRows)
        assertEquals(1, meta.nineKeyRows)
        assertEquals(1234L, meta.exportedAt)
    }

    @Test
    fun summaryCsvAndAliasTsvRoundTrip() {
        val rows = listOf(entry("xs", "喜欢", 2.0), entry("97", "喜欢", 3.0))
        val csv = String(LearningRecords.summaryCsv(rows), Charsets.UTF_8)
        assertTrue(csv.startsWith("code,word,count,lastUsedMs"))
        assertTrue(csv.contains("xs,喜欢,2.0,1000"))
        val aliases = LearningRecords.parseAliases(String(LearningRecords.aliasTsv(rows), Charsets.UTF_8))
        assertEquals(1, aliases.size)
        assertEquals("喜欢", aliases[0].word)
    }

    @Test
    fun calibrationIsBoundedAndNeutralWithoutEvents() {
        assertEquals(1.0, LearningRecords.calibrationFactor(0L, 0L), 0.0001)
        val happy = LearningRecords.calibrationFactor(100L, 0L)
        val sad = LearningRecords.calibrationFactor(0L, 100L)
        assertTrue(happy in LearningRecords.CALIBRATION_MIN..LearningRecords.CALIBRATION_MAX)
        assertTrue(sad in LearningRecords.CALIBRATION_MIN..LearningRecords.CALIBRATION_MAX)
        assertTrue(happy > sad)
    }

    @Test
    fun localEventLogIsCountedWithoutBeingExported() {
        val file = java.io.File.createTempFile("selection", ".log")
        file.deleteOnExit()
        file.writeText("select\t喜欢\nskip\t喜欢\nskip\t西\nunknown\tx\n")
        val counts = LearningRecords.eventCounts(file)
        assertEquals(1L, counts.selected)
        assertEquals(2L, counts.skipped)
        assertTrue(LearningRecords.calibrationFactorFor(file) in
            LearningRecords.CALIBRATION_MIN..LearningRecords.CALIBRATION_MAX)
    }

    @Test
    fun exportThenImportProducesCrossLayoutAliases() {
        val backup = LearningRecords.mergeSummed(
            emptyList(),
            listOf(entry("xs", "喜欢", 2.0), entry("97", "喜欢", 3.0))
        )
        val restored = LearningRecords.mergeSummed(emptyList(), backup)
        assertEquals(2, restored.size)
        val alias = LearningRecords.aliases(restored).single()
        assertEquals("喜欢", alias.word)
        assertTrue("xs" in alias.alphabetCodes)
        assertTrue("97" in alias.nineKeyCodes)
    }

    @Test
    fun nineKeyAliasMapsLettersToDigits() {
        assertEquals("97", LearningRecords.nineKeyAlias("xs"))
        assertEquals("646", LearningRecords.nineKeyAlias("nim"))
        assertEquals(null, LearningRecords.nineKeyAlias("x1"))
        assertEquals(null, LearningRecords.nineKeyAlias(""))
    }
}
