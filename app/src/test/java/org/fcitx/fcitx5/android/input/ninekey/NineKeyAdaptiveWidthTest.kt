/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G100：九键超长串自适应收窄 DP 单段宽度。
 *
 * 断言分两类：
 * 1. 阈值本身（短串 16 位不变、中串 10 位、长串 9 位）；
 * 2. 收窄后 DP 展开的状态转移确实变少（用 [NineKeyDpStats] 的计数，不依赖真机计时），
 *    并且仍然产出覆盖整条 buffer 的合法切分。
 */
class NineKeyAdaptiveWidthTest {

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
    fun shortRunKeepsLegacyWidth() {
        val legacy = NineKeyDpSegmenter.Options().maxSegmentDigits
        for (run in 2..NineKeyAdaptiveWidth.SHORT_RUN_MAX_DIGITS) {
            assertEquals("≤8 位仍按 $legacy 位单段", legacy, NineKeyAdaptiveWidth.maxSegmentDigits(run))
        }
        // 7 位短串：开关自适应后的 DP 结果与历史完全一致。
        val digits = "9694264"
        assertEquals(
            NineKeyDpSegmenter.segment(digits, snapshot, charSource, NineKeyDpSegmenter.Options()),
            NineKeyDpSegmenter.segment(
                digits, snapshot, charSource, NineKeyDpSegmenter.Options(adaptiveWidth = true)
            ),
        )
        val plan = requireNotNull(NineKeySegmentedCandidates.plan(digits, snapshot, charSource)) {
            "短串仍要产出分段"
        }
        assertEquals(digits, plan.sections.joinToString("") { it.digits })
    }

    @Test
    fun mediumRunNarrowsToTwoSyllables() {
        for (run in 9..NineKeyAdaptiveWidth.MEDIUM_RUN_MAX_DIGITS) {
            assertEquals(10, NineKeyAdaptiveWidth.maxSegmentDigits(run))
        }
        assertTrue(
            NineKeyAdaptiveWidth.maxSegmentDigits(12) < NineKeyAdaptiveWidth.maxSegmentDigits(8)
        )
        // 11 位：你好(5) + 世界(6)，两段都在 10 位以内，最优切分不受收窄影响。
        val digits = "64426744543"
        assertEquals("你好世界", NineKeyDpSegmenter.sentence(NineKeyDpSegmenter.segment(digits, snapshot, charSource)))
        val adaptive =
            NineKeyDpSegmenter.segment(digits, snapshot, charSource, NineKeyDpSegmenter.Options(adaptiveWidth = true))
        assertEquals("你好世界", NineKeyDpSegmenter.sentence(adaptive))
        assertEquals(2, adaptive.size)
    }

    @Test
    fun longRunNarrowsToNineDigits() {
        for (run in 13..40) {
            assertEquals(9, NineKeyAdaptiveWidth.maxSegmentDigits(run))
        }
        assertTrue(
            NineKeyAdaptiveWidth.maxSegmentDigits(13) < NineKeyAdaptiveWidth.maxSegmentDigits(12)
        )
        // 13 位：我想(7) + 吃饭(6)。长档 9 位特意留了 2 位余量，已有整句切分原样保留。
        val digits = "9694264244326"
        val plan = requireNotNull(NineKeySegmentedCandidates.plan(digits, snapshot, charSource)) {
            "13 位串仍要产出分段"
        }
        assertEquals(2, plan.sections.size)
        assertEquals("9694264", plan.sections[0].digits)
        assertEquals("244326", plan.sections[1].digits)
        assertEquals("我想吃饭", plan.sections.joinToString("") { it.words.first() })
    }

    @Test
    fun narrowPlanStillCoversWholeBuffer() {
        val runs = listOf(
            "9694264", // 7 位：短档
            "64426744543", // 11 位：中档
            "9694264244326", // 13 位：长档
            "5468426842674546", // 16 位：长档（今天 + 天气 + 今）
            "9694264244326244326", // 19 位：长档（我想 + 吃饭 + 吃饭）
        )
        for (digits in runs) {
            val plan = requireNotNull(NineKeySegmentedCandidates.plan(digits, snapshot, charSource)) {
                "no plan for $digits"
            }
            assertEquals(digits, plan.digits)
            assertEquals("各段位数和必须等于 buffer 长度：$digits", digits, plan.sections.joinToString("") { it.digits })
            assertTrue("每段都要有词：$digits", plan.sections.all { it.words.isNotEmpty() })
            assertTrue(
                "段数不超过上限：$digits",
                plan.sections.size <= NineKeySegmentedCandidates.MAX_SEGMENTS,
            )
        }
    }

    @Test
    fun longRunDpEnumeratesFewerTransitions() {
        // 16 位是键盘同步分段的上限（NineKeyDpWiring.MAX_DIGITS_SYNC），也是最值得省的档。
        // 实测：13 位 79 → 72 条 (start,len)，16 位 121 → 99 条。
        val cases = listOf(
            "9694264244326" to 8, // 13 位，至少降 8%
            "5468426842674546" to 15, // 16 位，至少降 15%
        )
        for ((digits, minDropPercent) in cases) {
            val legacy = NineKeyDpSegmenter.segment(digits, snapshot, charSource, NineKeyDpSegmenter.Options())
            val legacyStates = NineKeyDpStats.lastLiveStates
            val legacyEdges = NineKeyDpStats.lastEdgeProbes
            val adaptive = NineKeyDpSegmenter.segment(
                digits, snapshot, charSource, NineKeyDpSegmenter.Options(adaptiveWidth = true)
            )
            val adaptiveStates = NineKeyDpStats.lastLiveStates
            val adaptiveEdges = NineKeyDpStats.lastEdgeProbes
            println(
                "G100 $digits legacyStates=$legacyStates legacyEdges=$legacyEdges " +
                    "adaptiveStates=$adaptiveStates adaptiveEdges=$adaptiveEdges"
            )

            // 计数只在真的走通一条覆盖路径时才有意义。
            assertTrue("$digits legacy", legacy.isNotEmpty())
            assertTrue("$digits adaptive", adaptive.isNotEmpty())
            assertEquals(digits, NineKeyDpSegmenter.coveredDigits(adaptive))
            assertTrue(
                "$digits 可达状态数不该变多：$adaptiveStates vs $legacyStates",
                adaptiveStates <= legacyStates,
            )
            assertTrue("$digits DP 状态转移应从 $legacyEdges 降到 $adaptiveEdges", adaptiveEdges < legacyEdges)
            val dropPercent = 100 - adaptiveEdges * 100 / legacyEdges
            assertTrue(
                "$digits 至少降 $minDropPercent%，实际 $dropPercent%（$adaptiveEdges vs $legacyEdges）",
                dropPercent >= minDropPercent,
            )
        }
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
