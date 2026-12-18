/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * 用户反馈 ②：九键打 www（999）时，候选里没有「呜呜呜」，左栏也没有 www 的候选条。
 *
 * 这里的约定：
 *  - 整串都是同一个数字（www / xxx / ttt）时，左栏字母用标准 T9 字母表里该键的第一个字母，
 *    即 9 → w（而不是按拼音字频猜出来的 x），这样 www 才叫 www；
 *  - 「呜呜呜」在 t9-full 表里是 989898=呜呜呜，按拼音音节重复（wu'wu'wu）才查得到，
 *    不是按 999 的键位直接命中，所以候选条要有一条叠词规则把它捡回来。
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NineKeyRepeatedLetterWordsTest {

    private val assets: File by lazy {
        listOf(File("src/main/assets"), File("app/src/main/assets"))
            .firstOrNull { it.isDirectory }
            ?: throw AssertionError("missing assets under ${File(".").absolutePath}")
    }

    private val snapshot: NineKeyLexicon.Snapshot by lazy {
        val pinyin = File(assets, "usr/share/fcitx5/pinyin")
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY,
            loadTable(File(pinyin, "t9-index.txt")),
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyFull.parse(File(pinyin, "t9-full.txt").readLines().asSequence()),
            NineKeyAll.EMPTY,
        )
    }

    @Test
    fun repeatedDigitsUseTheStandardT9Letter() {
        // 9 键是 wxyz，重复三位就该是 www；7 键是 pqrs，重复三位是 ppp。
        assertEquals("www", NineKeyLiteralLetters.lettersFor("999"))
        assertEquals("ttt", NineKeyLiteralLetters.lettersFor("888"))
        assertEquals("ggg", NineKeyLiteralLetters.lettersFor("444"))
        assertEquals("ppp", NineKeyLiteralLetters.lettersFor("777"))
    }

    @Test
    fun mixedRunsKeepTheFrequencyGuess() {
        // xs 这类两键混排保持原来的字频猜测（971 之类），不能被本规则改掉。
        assertEquals("xs", NineKeyLiteralLetters.lettersFor("97"))
        assertEquals("xj", NineKeyLiteralLetters.lettersFor("95"))
        assertEquals("sj", NineKeyLiteralLetters.lettersFor("75"))
    }

    @Test
    fun wwwOffersTheReduplicatedWord() {
        val plan = requireNotNull(NineKeySegmentedCandidates.plan("999", snapshot)) { "no plan for 999" }
        val words = plan.chips().map { it.word }
        assertTrue("999 should still lead with its abbreviation: $words", words.contains("下周一"))
        assertTrue("www must surface 呜呜呜 in the strip: $words", words.contains("呜呜呜"))
    }

    @Test
    fun mixedRunsDoNotGetReduplicatedWords() {
        val plan = requireNotNull(NineKeySegmentedCandidates.plan("989898", snapshot)) { "no plan for 989898" }
        val words = plan.chips().map { it.word }
        // 989898 本身就在全拼表里，不能因为叠词规则被去重或重复插入。
        assertEquals(1, words.count { it == "呜呜呜" })
    }

    private fun loadTable(file: File): NineKeyTable {
        val entries = ArrayList<Pair<String, String>>()
        file.useLines { lines ->
            lines.forEach { line ->
                if (line.startsWith("#") || line.isBlank()) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val digits = line.substring(0, eq).trim()
                if (digits.isEmpty() || digits.any { it !in '2'..'9' }) return@forEach
                line.substring(eq + 1).split('|').forEach { word ->
                    val trimmed = word.trim()
                    if (trimmed.isNotEmpty()) entries += digits to trimmed
                }
            }
        }
        return NineKeyTable.of(entries.asSequence())
    }
}
