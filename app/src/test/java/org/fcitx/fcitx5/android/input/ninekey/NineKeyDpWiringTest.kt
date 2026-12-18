/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 二.8：整句 DP 候选的接线层（切段 / 组合 / 剪枝 / 回退），不重复 DP 本身的行为
 * （那由 [NineKeyDpSegmenterTest] 覆盖）。
 */
class NineKeyDpWiringTest {

    private val assets: File by lazy { assetsDir() }

    private val snapshot: NineKeyLexicon.Snapshot by lazy {
        val pinyin = File(assets, "usr/share/fcitx5/pinyin")
        val full = NineKeyFull.parse(File(pinyin, "t9-full.txt").readLines().asSequence())
        val index = loadTable(File(pinyin, "t9-index.txt"))
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY, index, NineKeyTable.EMPTY, NineKeyTable.EMPTY, full, NineKeyAll.EMPTY
        )
    }

    private val emptySnapshot: NineKeyLexicon.Snapshot by lazy {
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyFull.EMPTY,
            NineKeyAll.EMPTY,
        )
    }

    private val charSource: (String) -> List<String> by lazy {
        val byCode = HashMap<String, MutableList<String>>()
        File(assets, "ninekey/t9-chars.tsv").useLines { lines ->
            lines.forEach { line ->
                if (line.startsWith("#")) return@forEach
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEach
                val code = line.substring(0, tab).trim()
                val char = line.substring(tab + 1).trim()
                if (code.isEmpty() || char.length != 1) return@forEach
                byCode.getOrPut(code) { ArrayList() }.add(char)
            }
        }
        val frozen = byCode.mapValues { (_, chars) -> chars.toList() }
        return@lazy { code: String -> frozen[code].orEmpty() }
    }

    @Test
    fun wholeRunBecomesTheFirstSentenceCandidate() {
        val result = NineKeyDpWiring.sentences(
            raw = "5468426842674",
            snapshot = snapshot,
            charSource = charSource,
        )
        assertEquals(NineKeyDpWiring.Skip.NONE, result.skip)
        assertEquals(listOf("今天天气"), result.sentences)
    }

    @Test
    fun mixedDigitsAndShorthandComposeInOrder() {
        val looked = ArrayList<String>()
        val result = NineKeyDpWiring.sentences(
            raw = "5468426842674wo",
            snapshot = snapshot,
            charSource = charSource,
            abbrevLookup = { letters ->
                looked += letters
                listOf("我")
            },
        )
        assertEquals(NineKeyDpWiring.Skip.NONE, result.skip)
        assertEquals(listOf("今天天气我"), result.sentences)
        assertEquals(listOf("wo"), looked)
    }

    @Test
    fun overlongDigitRunIsSkippedInsteadOfBlockingTheStrip() {
        val result = NineKeyDpWiring.sentences(
            raw = "2".repeat(NineKeyDpWiring.MAX_DIGITS_SYNC + 1),
            snapshot = snapshot,
            charSource = charSource,
        )
        assertTrue(result.isEmpty)
        assertEquals(NineKeyDpWiring.Skip.TOO_LONG, result.skip)
    }

    @Test
    fun disabledFlagProducesNothing() {
        val result = NineKeyDpWiring.sentences(
            raw = "5468426842674",
            snapshot = snapshot,
            charSource = charSource,
            enabled = false,
        )
        assertTrue(result.isEmpty)
        assertEquals(NineKeyDpWiring.Skip.DISABLED, result.skip)
    }

    @Test
    fun blankInputProducesNothing() {
        for (raw in listOf("", "   ", "，。", "  ,  ")) {
            val result = NineKeyDpWiring.sentences(raw, snapshot, charSource)
            assertTrue("raw=$raw", result.isEmpty)
            assertEquals("raw=$raw", NineKeyDpWiring.Skip.BLANK, result.skip)
        }
    }

    @Test
    fun missingTableDeclinesInsteadOfCrashing() {
        val result = NineKeyDpWiring.sentences(
            raw = "5468426842674",
            snapshot = null,
            charSource = charSource,
        )
        assertTrue(result.isEmpty)
        assertEquals(NineKeyDpWiring.Skip.NO_TABLE, result.skip)
    }

    @Test
    fun uncoverableRunFallsBackToTheExistingStrip() {
        val result = NineKeyDpWiring.sentences(
            raw = "9999",
            snapshot = emptySnapshot,
            charSource = { emptyList() },
        )
        assertTrue(result.isEmpty)
        assertEquals(NineKeyDpWiring.Skip.NO_COVER, result.skip)
    }

    @Test
    fun mixedRunsNeverExceedThreeCombinations() {
        val result = NineKeyDpWiring.sentences(
            raw = "wo-ni",
            snapshot = snapshot,
            abbrevLookup = { letters ->
                if (letters == "wo") listOf("我", "窝", "握") else listOf("你", "尼", "拟")
            },
        )
        assertEquals(NineKeyDpWiring.Skip.NONE, result.skip)
        assertEquals(3, result.sentences.size)
        assertEquals("我你", result.sentences.first())
        assertTrue(result.sentences.all { it.length == 2 })
    }

    @Test
    fun unknownShorthandRunYieldsNothing() {
        val result = NineKeyDpWiring.sentences(
            raw = "wo",
            snapshot = snapshot,
            abbrevLookup = { emptyList() },
        )
        assertTrue(result.isEmpty)
        assertEquals(NineKeyDpWiring.Skip.NO_ABBREV, result.skip)
    }

    @Test
    fun shorthandAlternativesNeverExceedThree() {
        val result = NineKeyDpWiring.sentences(
            raw = "wo",
            snapshot = snapshot,
            abbrevLookup = { listOf("我", "窝", "握", "卧", "沃") },
        )
        assertEquals(NineKeyDpWiring.Skip.NONE, result.skip)
        assertEquals(listOf("我", "窝", "握"), result.sentences)
    }

    private fun loadTable(file: File): NineKeyTable {
        val entries = ArrayList<Pair<String, String>>(1024)
        file.useLines { lines ->
            lines.forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val digits = line.substring(0, eq)
                if (digits.length < 2 || !digits.all { it in '2'..'9' }) return@forEach
                line.substring(eq + 1).split('|').forEach { word ->
                    if (word.isNotEmpty()) entries.add(digits to word)
                }
            }
        }
        return NineKeyTable.of(entries.asSequence())
    }

    private fun assetsDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            if (dir == null) return@repeat
            val candidate = File(dir, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        error("app/src/main/assets not found from ${System.getProperty("user.dir")}")
    }
}
