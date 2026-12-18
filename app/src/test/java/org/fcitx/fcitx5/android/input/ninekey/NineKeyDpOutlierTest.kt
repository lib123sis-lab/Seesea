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
 * G116：整句 DP 的离群值（真机 `dp.sentence p95=21.14ms`）护栏。
 *
 * 不测毫秒，测**展开规模**：同一份真实词表下，开/关 [NineKeyDpAlternatives] 的
 * `adaptiveWidth` / `pruneBeforeBuild` 各跑一遍，用
 * [NineKeyDpAlternatives.NineKeyDpSentenceStats] 的计数做 A/B，并断言降级只在“少做事”：
 *
 * 1. 输出必须是基线输出的子集（实测这里是逐字相同）；
 * 2. 基线 Top-1 仍在输出里且仍是第一位。
 *
 * 允许少给第 2/3 条备选，不允许改变首候选 —— 但当前实现连备选都没少，见 test 3。
 */
class NineKeyDpOutlierTest {

    /** 16 位：`today weather` 再连打 `546`，真机上就是这类连打把 dp.sentence 顶到 20ms+。 */
    private val sixteenDigits = "5468426842674546"

    /** 13 位：`bushihenlijie`，没有整串词条，必然走完整 DP。 */
    private val thirteenDigits = "2874443654543"

    @Test
    fun adaptiveWidthCutsSpanProbesAndKeepsTopOne() {
        for (digits in listOf(thirteenDigits, sixteenDigits)) {
            val baseline = NineKeyDpAlternatives.sentences(
                digits, realSnapshot, realCharSource, adaptiveWidth = false,
            )
            val baselineProbes = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastEdgeProbes
            val baselineTransitions = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastTransitions
            val baselineBuilt = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastStatesBuilt

            val narrow = NineKeyDpAlternatives.sentences(
                digits, realSnapshot, realCharSource, adaptiveWidth = true,
            )
            val narrowProbes = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastEdgeProbes
            val narrowTransitions = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastTransitions
            val narrowBuilt = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastStatesBuilt

            assertTrue("${digits.length} 位应有可枚举的跨度: $baselineProbes", baselineProbes > 0)
            assertTrue(
                "${digits.length} 位收窄后跨度应更少: $baselineProbes -> $narrowProbes",
                narrowProbes < baselineProbes,
            )
            // 长跨度（10–13 位）在真实词表里几乎没有候选，所以“尝试数”几乎不变；
            // 省掉的是每个跨度的固定成本：3 次词表查询 + 1 次单字查询 + ≤3 次 LM。
            assertTrue(
                "${digits.length} 位收窄后尝试数不应上升: $baselineTransitions -> $narrowTransitions",
                narrowTransitions <= baselineTransitions,
            )
            assertSubsetAndSameTopOne(digits, baseline, narrow)
            println(
                "G116 width $digits probes=$baselineProbes->$narrowProbes " +
                    "transitions=$baselineTransitions->$narrowTransitions built=$baselineBuilt->$narrowBuilt"
            )
        }
    }

    @Test
    fun admissionGateCutsStateBuildsOnShortRuns() {
        // 4–8 位是自适应宽度碰不到的区间：这一档只能靠入桶前的排名门省 State 构造。
        // 4 位的 5468/54684 是整串词条（走快速路径，不跑 DP），这里挑真会跑 DP 的串。
        for (digits in listOf("546842", "546846", "54684268", "546842684")) {
            val baseline = NineKeyDpAlternatives.sentences(
                digits, realSnapshot, realCharSource, pruneBeforeBuild = false,
            )
            val baselineBuilt = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastStatesBuilt
            val baselineDropped = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastDroppedTransitions

            val pruned = NineKeyDpAlternatives.sentences(
                digits, realSnapshot, realCharSource, pruneBeforeBuild = true,
            )
            val prunedBuilt = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastStatesBuilt
            val prunedDropped = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastDroppedTransitions

            assertEquals("基线不该有剪枝: $digits", 0, baselineDropped)
            assertTrue("$digits 入桶门应真的剪掉转移", prunedDropped > 0)
            assertTrue(
                "$digits 物化转移应明显更少: $baselineBuilt -> $prunedBuilt",
                prunedBuilt * 2 <= baselineBuilt,
            )
            assertSubsetAndSameTopOne(digits, baseline, pruned)
            println("G116 gate $digits built=$baselineBuilt->$prunedBuilt dropped=$prunedDropped")
        }
    }

    @Test
    fun defaultPipelineKeepsBaselineOutputOnRealTables() {
        // 4–16 位整段语料：真实词表 + 真实单字表。两处优化都开后，输出必须与基线逐字相同
        // （比“子集 + 保住 Top-1”更强：入桶门的保留集合与旧 prune 完全一致）。
        val corpus = listOf(
            "5468", "54684", "546842", "5468426", "54684268", "546842684",
            "5468426842", "54684268426", "546842684267", "5468426842674",
            "2874443654543", "7443684269664", "943744", "546846", "9437436582453",
            "866494645426", "42622", "5454354543", sixteenDigits,
        )
        var dpRuns = 0
        for (digits in corpus) {
            val baseline = NineKeyDpAlternatives.sentences(
                digits, realSnapshot, realCharSource, adaptiveWidth = false, pruneBeforeBuild = false,
            )
            val dpProbes = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastEdgeProbes
            val current = NineKeyDpAlternatives.sentences(
                digits, realSnapshot, realCharSource, adaptiveWidth = true, pruneBeforeBuild = true,
            )
            if (dpProbes > 0) dpRuns++
            assertSubsetAndSameTopOne(digits, baseline, current)
            assertEquals("$digits 输出应与基线逐字相同", baseline, current)
        }
        assertTrue("语料里应有真实 DP 路径（不是全走整串快速路径）: $dpRuns", dpRuns >= 10)
    }

    @Test
    fun sixteenDigitWorstCaseIsBounded() {
        NineKeyDpAlternatives.sentences(
            sixteenDigits, realSnapshot, realCharSource, adaptiveWidth = false, pruneBeforeBuild = false,
        )
        val baselineProbes = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastEdgeProbes
        val baselineTransitions = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastTransitions
        val baselineBuilt = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastStatesBuilt

        NineKeyDpAlternatives.sentences(sixteenDigits, realSnapshot, realCharSource)
        val probes = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastEdgeProbes
        val transitions = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastTransitions
        val built = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastStatesBuilt
        val dropped = NineKeyDpAlternatives.NineKeyDpSentenceStats.lastDroppedTransitions

        // 16 位全枚举是 n(n+1)/2 = 136 个跨度；每段最多 9 位 → 上限 108（空 position 会更少）。
        assertTrue("baseline probes=$baselineProbes", baselineProbes in 109..136)
        assertTrue("probes=$probes", probes <= 108)
        assertTrue("probes 应变少: $baselineProbes -> $probes", probes < baselineProbes)
        // 每个跨度最多 3 条存活路径 × 6 个候选；物化后每位置最多 3 条。
        assertTrue("transitions=$transitions", transitions <= 108 * 3 * 6)
        assertTrue("built=$built", built <= 108 * 3)
        assertTrue("dropped=$dropped", dropped > 0)
        assertTrue(
            "16 位物化转移应至少减半: $baselineBuilt -> $built",
            built * 2 <= baselineBuilt,
        )
        assertTrue(
            "16 位尝试数不应上升: $baselineTransitions -> $transitions",
            transitions <= baselineTransitions,
        )
        println(
            "G116 dp16 probes=$baselineProbes->$probes transitions=$baselineTransitions->$transitions " +
                "built=$baselineBuilt->$built dropped=$dropped"
        )
    }

    private fun assertSubsetAndSameTopOne(digits: String, baseline: List<String>, current: List<String>) {
        val extra = current.filterNot { baseline.contains(it) }
        assertTrue("$digits 出现了基线没有的候选: $extra (baseline=$baseline, current=$current)", extra.isEmpty())
        if (baseline.isEmpty()) return
        assertTrue("$digits 丢了基线 Top-1: ${baseline.first()} 不在 $current", current.contains(baseline.first()))
        assertEquals("$digits 首候选变了: $current", baseline.first(), current.first())
    }

    // ---- 真实资产（与 NineKeyDpAlternativesTest 同源的轻量副本） -------------------------

    private val assets: File by lazy { assetsDir() }

    private val realSnapshot: NineKeyLexicon.Snapshot by lazy {
        val pinyin = File(assets, "usr/share/fcitx5/pinyin")
        val fullTable = NineKeyFull.parse(File(pinyin, "t9-full.txt").readLines().asSequence())
        val index = loadTable(File(pinyin, "t9-index.txt"))
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY, index, NineKeyTable.EMPTY, NineKeyTable.EMPTY, fullTable, NineKeyAll.EMPTY,
        )
    }

    private val realCharSource: (String) -> List<String> by lazy {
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
        val frozen: Map<String, List<String>> = byCode.mapValues { (_, chars) -> chars.toList() }
        return@lazy { code: String -> frozen[code].orEmpty() }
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
            val current = dir ?: return@repeat
            val candidate = File(current, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            dir = current.parentFile
        }
        error("app/src/main/assets not found from ${System.getProperty("user.dir")}")
    }
}
