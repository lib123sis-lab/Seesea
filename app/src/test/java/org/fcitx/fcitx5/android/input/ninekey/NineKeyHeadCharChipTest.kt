/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 用户反馈 ①：长句里「先上屏一段」之后，剩下那一串的单字爬不出来。
 *
 * 复现路径（用户原话）：打 `yedediqizhang`，候选里有「第七章」；先上屏「夜的」，剩下的
 * `diqizhang` 仍然能给出「第七章」，但整条候选条里没有「第」。
 *
 * 词表实测：`347494264` 在 t9-full 里是一整条多字词条（第四章 / 第七张 / 第七章 / 第四项），
 * 于是 DP 只会切出一段、段内候选全是多字词，单字「第」既不在段候选里，也没有任何候选条的
 * 名额——它只能通过 `t9-chars` 的 `34` 桶查到，而 DP 因为字分太低不会切出单字段。
 *
 * 这里锁两件事：整串被多字词条吃满时，首位单字仍然要有一条能点的 chip；点完它之后，剩下的
 * 数字继续留在 preedit 里（不是把整串都消耗掉）。
 */
class NineKeyHeadCharChipTest {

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

    private fun requirePlan(digits: String): NineKeySegmentedCandidates.Plan =
        requireNotNull(
            NineKeySegmentedCandidates.plan(digits, snapshot, charSource)
        ) { "no plan for $digits" }

    private fun assetsDir(): File =
        listOf(File("src/main/assets"), File("app/src/main/assets"))
            .firstOrNull { it.isDirectory }
            ?: throw AssertionError("missing assets under ${File(".").absolutePath}")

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

    /** 整串命中多字词条时，「第」仍然要在候选条上出现，并且只吃掉它自己的音节。 */
    @Test
    fun theWholeRunPhraseKeepsItsHeadCharReachable() {
        val plan = requirePlan("347494264")
        val chips = plan.chips()
        val words = chips.map { it.word }
        assertTrue("第七章 must still be offered: $words", "第七章" in words)

        val head = chips.firstOrNull { it.word == "第" }
        assertNotNull("第 must stay reachable next to the phrase: $words", head)
        assertEquals("consumed digits of 第", "34", head!!.consumedDigits)
        assertEquals("remaining digits after 第", "7494264", head.remainingDigits)
        assertEquals(
            "the head chip must resolve against the live buffer",
            head,
            NineKeySegmentedCandidates.resolve(chips, "第", "347494264"),
        )
    }

    /** 点「第」只上屏这一个字，剩下的 `7494264` 必须还能继续查候选。 */
    @Test
    fun committingTheHeadCharLeavesTheRestOfTheRun() {
        val plan = requirePlan("347494264")
        val head = requireNotNull(plan.chips().firstOrNull { it.word == "第" })
        assertEquals("7494264", head.remainingDigits)

        val refreshed = requirePlan(head.remainingDigits)
        assertEquals("7494264", refreshed.digits)
        assertTrue(
            "the remaining run must still produce candidates",
            refreshed.chips().isNotEmpty(),
        )
    }

    /** 用户的原话路径：先上屏「夜的」，剩下那一串里必须有「第」。 */
    @Test
    fun afterCommittingThePhrasePrefixTheRemainingRunStillOffersTheHeadChar() {
        val full = requirePlan("9333347494264")
        val night = requireNotNull(full.chips().firstOrNull { it.word == "夜的" }) {
            "夜的 must be offered for 9333347494264: ${full.chips().map { it.word }}"
        }
        assertEquals("347494264", night.remainingDigits)

        val rest = requirePlan(night.remainingDigits)
        assertTrue(
            "第 must survive after the 夜的 commit: ${rest.chips().map { it.word }}",
            rest.chips().any { it.word == "第" },
        )
    }
}
