/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * 用户反馈 ①：上屏一段之后，候选条必须立刻换成「接下来这段拼音」的候选。
 *
 * 键盘侧的做法是「上屏 → 把剩余数字写回 session → 同帧 publishLocalCandidates」，所以这里的
 * 纯逻辑等价物是：`remaining = chip.remainingDigits`，再拿 remaining 重新查一次分段计划。
 * 关键断言有两条：剩下的数字必须完整覆盖剩余段；重查出来的计划绝不能复用上一轮的分段/候选。
 */
class NineKeyPostCommitRefreshTest {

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

    private val digits = "9694264244326"

    @Test
    fun committingFirstSectionLeavesTheRestForTheNextQuery() {
        val plan = requirePlan(digits)
        val first = plan.chips().first { it.sectionIndex == 0 }

        val remaining = first.remainingDigits
        assertEquals("244326", remaining)

        // 键盘上屏后会 session.mirror(remaining) 并同帧 publish；这里直接重查这一串。
        val refreshed = requirePlan(remaining)
        assertEquals(remaining, refreshed.digits)
        assertEquals("吃饭", refreshed.sections.first().words.first())
    }

    @Test
    fun committingTheLastSectionLeavesNothingToQuery() {
        val plan = requirePlan(digits)
        val lastSection = plan.sections.lastIndex
        val last = plan.chips().last { it.sectionIndex == lastSection }

        assertEquals("", last.remainingDigits)
        assertNull("剩余为空时不再有分段计划", NineKeySegmentedCandidates.plan("", snapshot, charSource))
    }

    @Test
    fun refreshedPlanCoversOnlyTheRemainingDigits() {
        val plan = requirePlan(digits)
        val first = plan.chips().first()
        val refreshed = requirePlan(first.remainingDigits)

        // 剩余段拼起来正好等于 remaining，且不再包含已经上屏的那一段。
        assertEquals(first.remainingDigits, refreshed.sections.joinToString("") { it.digits })
        assertEquals(plan.remainingAfter(0), refreshed.digits)
        assertFalse(refreshed.digits.contains(plan.sections[0].digits))
    }

    @Test
    fun refreshedPlanDoesNotReuseThePreviousSections() {
        val plan = requirePlan(digits)
        val first = plan.chips().first()
        val refreshed = requirePlan(first.remainingDigits)

        assertNotEquals(first.word, refreshed.sections.first().words.first())
    }

    @Test
    fun aChipFromThePreviousRoundCannotCommitAfterMoreTyping() {
        val plan = requirePlan(digits)
        val chip = plan.chips().first()
        val chips = plan.chips()

        assertNotNull(NineKeySegmentedCandidates.resolve(chips, chip.word, digits))
        // 用户又按了一个键 → 旧 chip 的边界失效，必须走普通的候选上屏路径。
        assertNull(NineKeySegmentedCandidates.resolve(chips, chip.word, digits + "6"))
        // 上屏后 preedit 换成剩余串 → 旧 chip 同样应当被拒绝。
        assertNull(NineKeySegmentedCandidates.resolve(chips, chip.word, chip.remainingDigits))
    }

    @Test
    fun emptyOrGarbageBuffersNeverProduceARefreshPlan() {
        assertNull(NineKeySegmentedCandidates.plan("", snapshot, charSource))
        assertNull(NineKeySegmentedCandidates.plan("0", snapshot, charSource))
        assertNull(NineKeySegmentedCandidates.plan("244326x", snapshot, charSource))
        assertNull(NineKeySegmentedCandidates.plan("244326", null, charSource))
    }

    private fun requirePlan(raw: String): NineKeySegmentedCandidates.Plan =
        requireNotNull(NineKeySegmentedCandidates.plan(raw, snapshot, charSource)) {
            "expected a segmented plan for $raw"
        }

    private fun loadTable(file: File): NineKeyTable {
        val entries = ArrayList<Pair<String, String>>(1024)
        file.useLines { lines ->
            lines.forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val code = line.substring(0, eq)
                if (code.length < 2 || !code.all { it in '2'..'9' }) return@forEach
                line.substring(eq + 1).split('|').forEach { word ->
                    if (word.isNotEmpty()) entries.add(code to word)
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
