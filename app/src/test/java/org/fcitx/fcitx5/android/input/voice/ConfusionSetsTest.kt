/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.lm.ConfusionSets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConfusionSetsTest {

    private fun temp(content: String): File =
        File.createTempFile("confusion", ".tsv").apply {
            writeText(content)
            deleteOnExit()
        }

    @Test
    fun parsesBothTablesInBothDirectionsAndDeduplicates() {
        val pinyin = temp(
            """
            甲	乙
            甲	乙
            乙	甲
            丙丁	戊
            """.trimIndent() + "\n"
        )
        val stroke = temp("甲\t丙\n")

        val sets = ConfusionSets.loadFiles(pinyin, stroke)!!
        assertEquals(listOf('乙'), sets.samePinyin('甲').toList())
        assertEquals(listOf('甲'), sets.samePinyin('乙').toList())
        assertEquals(listOf('丙'), sets.sameStroke('甲').toList())
        assertTrue(sets.samePinyin('丙').isEmpty())
        assertTrue(sets.sameStroke('乙').isEmpty())
    }

    @Test
    fun missingFilesReturnNull() {
        val stroke = temp("甲\t丙\n")
        assertNull(ConfusionSets.loadFiles(File("does-not-exist-pinyin.tsv"), stroke))
        assertNull(ConfusionSets.loadFiles(stroke, File("does-not-exist-stroke.tsv")))
        assertNull(ConfusionSets.loadFiles(temp(""), temp("")))
    }

    @Test
    fun malformedLinesAreIgnoredAndEmptyTablesYieldNull() {
        val pinyin = temp("not a pair\n甲\n甲\t乙\t丙\n")
        val stroke = temp("also malformed\n")
        assertNull(ConfusionSets.loadFiles(pinyin, stroke))
    }

    @Test
    fun similarityUsesThreeTiers() {
        val sets = ConfusionSets.loadFiles(
            temp("甲\t乙\n"),
            temp("甲\t丙\n"),
        )!!

        assertEquals(1.0, sets.similarity('甲', '乙'), 0.0)
        assertEquals(1.0, sets.similarity('乙', '甲'), 0.0)
        assertEquals(0.5, sets.similarity('甲', '丙'), 0.0)
        assertEquals(1.0, sets.similarity('甲', '甲'), 0.0)
        assertEquals(0.0, sets.similarity('乙', '丙'), 0.0)
    }

    @Test
    fun lookupReturnsEmptyArrayForUnknownCharacters() {
        val sets = ConfusionSets.loadFiles(temp("甲\t乙\n"), temp(""))!!
        assertEquals(0, sets.samePinyin('丁').size)
        assertEquals(0, sets.sameStroke('丁').size)
    }
}
