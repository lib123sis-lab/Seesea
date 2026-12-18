/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 二.9 分段候选的数据层测试：DP 切出来的每一段都要带自己的 topN，候选条上的每一条要能算清
 * 「点它消耗哪些数字、还剩哪些数字」——上屏后重查就靠这两件事。
 */
class NineKeySegmentedCandidatesTest {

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

    /** 「我想吃饭」= 我想 + 吃饭，DP 能切出两段。 */
    private val twoSectionDigits = "9694264244326"

    @Test
    fun selectedSyllableRejectsCompetingPlansForTheSameDigits() {
        val plan = NineKeySegmentedCandidates.Plan(
            "4826",
            listOf(NineKeySegmentedCandidates.Section(
                "4826", listOf("古坳", "幻"), 1.0, NineKeyDpSegmenter.Source.FULL, "gu ao",
            )),
        )
        val readings = mapOf("古坳" to "gu'ao", "幻" to "huan")
        val matched = plan.restrictTo(listOf("huan"), readings::get)
        assertNotNull(matched)
        assertEquals(listOf("幻"), matched!!.chips().map { it.word })
        assertEquals(listOf("huan"), matched.sections.map { it.reading })
        assertNull(plan.restrictTo(listOf("hu", "an"), readings::get))
    }

    @Test
    fun compatiblePlanRetainsTheDigitsNeededForPartialCommit() {
        val plan = requirePlan(twoSectionDigits)
        val readings = mapOf("我想" to "wo'xiang", "吃饭" to "chi'fan")
        val matched = plan.restrictTo(listOf("wo", "xiang", "chi", "fan"), readings::get)
        assertNotNull(matched)
        assertEquals("9694264", matched!!.chips().first().consumedDigits)
        assertEquals("244326", matched.chips().first().remainingDigits)
        assertNull(plan.restrictTo(listOf("wo", "xiang", "chi"), readings::get))
    }

    @Test
    fun longRunIsSplitIntoSectionsInsteadOfOneSentence() {
        val plan = requirePlan(twoSectionDigits)
        assertEquals(2, plan.sections.size)
        assertEquals("9694264", plan.sections[0].digits)
        assertEquals("244326", plan.sections[1].digits)
        assertEquals("我想", plan.sections[0].words.first())
        assertEquals("吃饭", plan.sections[1].words.first())
        assertEquals("我想吃饭", plan.sentence)
    }

    @Test
    fun everySectionKeepsItsOwnTopNCandidates() {
        val plan = requirePlan(twoSectionDigits)
        assertTrue(plan.sections.all { it.words.isNotEmpty() })
        assertTrue(
            "每段最多 ${NineKeySegmentedCandidates.WORDS_PER_SEGMENT} 条",
            plan.sections.all { it.words.size <= NineKeySegmentedCandidates.WORDS_PER_SEGMENT },
        )
        assertTrue(
            "段内候选不重复",
            plan.sections.all { section -> section.words.size == section.words.toSet().size },
        )
        assertEquals(plan.sections.map { it.words }, plan.sectionWords())
    }

    @Test
    fun chipsCarryConsumedAndRemainingDigits() {
        val plan = requirePlan(twoSectionDigits)
        val chips = plan.chips()
        assertTrue(chips.isNotEmpty())

        val first = chips.first { it.sectionIndex == 0 }
        assertEquals("9694264", first.consumedDigits)
        assertEquals("244326", first.remainingDigits)

        val last = chips.last { it.sectionIndex == plan.sections.lastIndex }
        assertEquals(twoSectionDigits, last.consumedDigits)
        assertEquals("", last.remainingDigits)
    }

    @Test
    fun remainingAfterAndConsumedUpToCoverEverySection() {
        val plan = requirePlan(twoSectionDigits)
        assertEquals("9694264", plan.consumedUpTo(0))
        assertEquals("244326", plan.remainingAfter(0))
        assertEquals(twoSectionDigits, plan.consumedUpTo(1))
        assertEquals("", plan.remainingAfter(1))
        assertEquals("", plan.consumedUpTo(-1))
        assertEquals("", plan.remainingAfter(plan.sections.size))
    }

    @Test
    fun chipsAreUniqueAndCapped() {
        val plan = requirePlan(twoSectionDigits)
        val chips = plan.chips()
        assertEquals(chips.map { it.word }.toSet().size, chips.size)
        assertTrue(chips.size <= NineKeySegmentedCandidates.MAX_CHIPS)
    }

    @Test
    fun resolveAcceptsTheCurrentChipAndRejectsStaleOnes() {
        val plan = requirePlan(twoSectionDigits)
        val chips = plan.chips()
        val second = chips.first { it.sectionIndex == 1 }
        assertEquals(second, NineKeySegmentedCandidates.resolve(chips, second.word, twoSectionDigits))

        // 又按了一个键：串变长，旧 chip 的数字边界不再成立。
        assertNull(NineKeySegmentedCandidates.resolve(chips, second.word, twoSectionDigits + "8"))
        // 标签已经不在这一轮里。
        assertNull(NineKeySegmentedCandidates.resolve(chips, "不存在的词", twoSectionDigits))
        // 空的候选表 / 空 buffer。
        assertNull(NineKeySegmentedCandidates.resolve(emptyList(), second.word, twoSectionDigits))
        assertNull(NineKeySegmentedCandidates.resolve(chips, second.word, ""))
    }

    @Test
    fun nonDigitShortAndOversizedRunsAreDeclined() {
        assertNull(NineKeySegmentedCandidates.plan("", snapshot, charSource))
        assertNull(NineKeySegmentedCandidates.plan("9", snapshot, charSource))
        assertNull(NineKeySegmentedCandidates.plan("abc", snapshot, charSource))
        assertNull(NineKeySegmentedCandidates.plan("96a426", snapshot, charSource))
        val oversized = buildString {
            repeat(NineKeySegmentedCandidates.MAX_DIGITS + 1) { append('9') }
        }
        assertNull(NineKeySegmentedCandidates.plan(oversized, snapshot, charSource))
        // 词表还没加载：调用方必须能退回整句候选，而不是抛异常。
        assertNull(NineKeySegmentedCandidates.plan(twoSectionDigits, null, charSource))
    }

    @Test
    fun readingsAreOptionalAndNeverBreakThePlan() {
        val plan = NineKeySegmentedCandidates.plan(
            raw = twoSectionDigits,
            snapshot = snapshot,
            charSource = charSource,
            readingOf = { throw IllegalStateException("reading table swapped") },
        )
        assertNotNull(plan)
        assertTrue(plan!!.sections.all { it.reading.isEmpty() })
        // 正常读音只用于表头，不影响切分。
        val withReadings = NineKeySegmentedCandidates.plan(
            raw = twoSectionDigits,
            snapshot = snapshot,
            charSource = charSource,
            readingOf = { word -> if (word == "我想") "wo xiang" else null },
        )
        assertEquals("wo xiang", withReadings!!.sections[0].reading)
        assertEquals("", withReadings.sections[1].reading)
    }

    @Test
    fun segmentCountStaysWithinTheDeclaredCap() {
        val plan = requirePlan(twoSectionDigits)
        assertTrue(plan.sections.size <= NineKeySegmentedCandidates.MAX_SEGMENTS)
        assertFalse(plan.isEmpty)
        assertEquals(twoSectionDigits, plan.sections.joinToString("") { it.digits })
    }

    private fun requirePlan(digits: String): NineKeySegmentedCandidates.Plan =
        requireNotNull(NineKeySegmentedCandidates.plan(digits, snapshot, charSource)) {
            "expected a segmented plan for $digits"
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
