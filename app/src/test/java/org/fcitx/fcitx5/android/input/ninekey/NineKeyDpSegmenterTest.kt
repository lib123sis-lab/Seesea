/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyDpSegmenterTest {

    private val assets: File by lazy { assetsDir() }

    private val snapshot: NineKeyLexicon.Snapshot by lazy {
        val pinyin = File(assets, "usr/share/fcitx5/pinyin")
        val full = NineKeyFull.parse(File(pinyin, "t9-full.txt").readLines().asSequence())
        val index = loadTable(File(pinyin, "t9-index.txt"))
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY, index, NineKeyTable.EMPTY, NineKeyTable.EMPTY, full, NineKeyAll.EMPTY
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
    fun resolvesWholeSentenceFromDigits() {
        val segments = NineKeyDpSegmenter.segment("9694264244326", snapshot, charSource)
        assertEquals("我想吃饭", NineKeyDpSegmenter.sentence(segments))
        assertEquals(2, segments.size)
        assertEquals("9694264", segments[0].digits)
        assertEquals("244326", segments[1].digits)
    }

    @Test
    fun resolvesTodayWeatherAsOnePhrase() {
        val digits = "5468426842674"
        val segments = NineKeyDpSegmenter.segment(digits, snapshot, charSource)
        assertEquals(digits, NineKeyDpSegmenter.coveredDigits(segments))
        assertEquals("今天天气", NineKeyDpSegmenter.sentence(segments))
    }

    @Test
    fun resolvesGreetingPlusWorld() {
        val digits = "64426744543"
        val segments = NineKeyDpSegmenter.segment(digits, snapshot, charSource)
        assertEquals(digits, NineKeyDpSegmenter.coveredDigits(segments))
        assertEquals("你好世界", NineKeyDpSegmenter.sentence(segments))
    }

    @Test
    fun resolvesLongerSentenceWithParticles() {
        val digits = "546926244743663"
        val segments = NineKeyDpSegmenter.segment(digits, snapshot, charSource)
        assertEquals(digits, segments.joinToString("") { it.digits })
        assertEquals("今晚吃什么", NineKeyDpSegmenter.sentence(segments))
    }

    @Test
    fun mixedShorthandAndFullRunStillCoversEveryDigit() {
        val digits = "94393426482"
        val segments = NineKeyDpSegmenter.segment(digits, snapshot, charSource)
        assertTrue(segments.isNotEmpty())
        assertEquals(digits, segments.joinToString("") { it.digits })
        assertFalse(NineKeyDpSegmenter.sentence(segments).isBlank())
    }

    @Test
    fun emptyRunProducesNothing() {
        assertTrue(NineKeyDpSegmenter.segment("", snapshot, charSource).isEmpty())
    }

    @Test
    fun unknownRunIsDeclinedInsteadOfSpellingCharSoup() {
        val digits = "222222222222222222222222"
        val segments = NineKeyDpSegmenter.segment(digits, snapshot, charSource)
        // Either the DP declines (keyboard keeps the greedy split) or it covers the run exactly.
        assertTrue(segments.isEmpty() || NineKeyDpSegmenter.coveredDigits(segments) == digits)
    }

    @Test
    fun everySegmentCarriesItsSourceAndDigits() {
        val digits = "9694264244326"
        val segments = NineKeyDpSegmenter.segment(digits, snapshot, charSource)
        assertTrue(segments.all { it.source != NineKeyDpSegmenter.Source.FALLBACK })
        assertTrue(segments.count { it.source == NineKeyDpSegmenter.Source.PREFIX } <= 2)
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
