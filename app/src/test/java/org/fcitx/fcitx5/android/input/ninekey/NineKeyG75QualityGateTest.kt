/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G75：九键展开窗「低质长句」质量门的规格测试（先红后绿）。
 *
 * 真机现象：`zheshenkuaile`（13 位 `9437436582453`）的展开窗出现
 * `遮山镇快乐` / `这深圳快乐` / `遮山镇哭` / `这时真苦`——每段都合法、整句不是人话。
 *
 * 这里分两层验证：
 * - **规则层**（[NineKeyQualityGate]）：简拼桶长度、ABBREV 字数/首字母校验、DP 整句的段数/弱段/平均分；
 * - **真实词表层**（`t9-full` + `t9-index` + `t9-chars`）：合法短句（`zheshi` → 这是）不能被误伤，
 *   长串噪声不能再从 DP 漏出来。
 *
 * 注意：`遮山镇快乐` 的完整拼音是 16 位、`这深圳快乐` 是 17 位，而九键 buffer 是
 * 「每字母一键」的 13 位串，DP 各段位数之和必须等于 buffer，所以这两条串本来就拼不出来
 * （它们来自 26 键/LM 路径）。断言它们不出现是**下限**保护：真正被这道门砍掉的是
 * 「单字/简拼段拼长串」，下面的合成表用例覆盖这条路径。
 */
class NineKeyG75QualityGateTest {

    private val assets: File by lazy { assetsDir() }
    private val pinyinDir: File by lazy { File(assets, "usr/share/fcitx5/pinyin") }

    private val fullTable: NineKeyFull by lazy {
        NineKeyFull.parse(File(pinyinDir, "t9-full.txt").readLines().asSequence())
    }

    private val indexTable: NineKeyTable by lazy { loadTable(File(pinyinDir, "t9-index.txt")) }

    private val englishTable: NineKeyTable by lazy {
        NineKeyCandidateRules.parseEnglishTable(
            File(pinyinDir, "t9-en.txt").readLines().asSequence()
        )
    }

    private val snapshot: NineKeyLexicon.Snapshot by lazy {
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY,
            indexTable,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            fullTable,
            NineKeyAll.EMPTY,
        )
    }

    private val charSource: (String) -> List<String> by lazy { loadCharSource() }

    // ---- 规则层：P0 简拼桶 ----------------------------------------------

    @Test
    fun initialsBucketOnlyEnabledForShortRuns() {
        assertTrue("5 位应启用", NineKeyQualityGate.initialsBucketEnabled(5))
        assertTrue("边界 6 位（2 音节上限）应启用", NineKeyQualityGate.initialsBucketEnabled(6))
        assertFalse("7 位（3 音节起）应关闭", NineKeyQualityGate.initialsBucketEnabled(7))
        assertFalse("13 位必须关闭", NineKeyQualityGate.initialsBucketEnabled(13))
    }

    @Test
    fun abbrevWordMustMatchSyllableCountAndLetters() {
        // 遮山镇快乐 = 5 字 / 4 音节，首字母 zszkl；输入 zskl → 两条都不过。
        assertFalse(NineKeyQualityGate.acceptsAbbrevWord("遮山镇快乐", 4, "zskl", "zszkl"))
        // 字数超了：即使首字母对得上也拒绝。
        assertFalse(NineKeyQualityGate.acceptsAbbrevWord("遮山镇快乐", 4, "zszkl", "zszkl"))
        // 首字母多一个字母、字数合法：拒绝。
        assertFalse(NineKeyQualityGate.acceptsAbbrevWord("真快乐", 4, "zskl", "zkl"))
        // 这身快乐：4 字 4 音节、zskl == zskl → 放行。
        assertTrue(NineKeyQualityGate.acceptsAbbrevWord("这身快乐", 4, "zskl", "zskl"))
        // 读音缺失（词表没有这个词）不因缺证据误杀。
        assertTrue(NineKeyQualityGate.acceptsAbbrevWord("这身快乐", 4, "zskl", null))
    }

    // ---- 规则层：P1 DP 整句质量门 ---------------------------------------

    @Test
    fun qualityGateRejectsWeakSegmentsOnLongRuns() {
        assertFalse(
            "8 位 + 2 个单字段：整句不可信",
            NineKeyQualityGate.acceptsSentence(digits = 8, segments = 2, weakSegments = 2, avgWordScore = 0.0),
        )
        assertFalse(
            "4 段以上必须每段都是词表词",
            NineKeyQualityGate.acceptsSentence(digits = 6, segments = 4, weakSegments = 1, avgWordScore = 0.0),
        )
        assertTrue(
            "6 位 + 3 个单字段：短串里的单字是合法中文（我/你）",
            NineKeyQualityGate.acceptsSentence(digits = 6, segments = 3, weakSegments = 3, avgWordScore = 0.0),
        )
        assertTrue(
            "8 位 2 强段：长句只要每段是词就保留",
            NineKeyQualityGate.acceptsSentence(digits = 8, segments = 2, weakSegments = 0, avgWordScore = 0.0),
        )
    }

    @Test
    fun qualityGateEnforcesAverageScoreThreshold() {
        assertTrue(
            "阈值边界 -8.0 本身通过",
            NineKeyQualityGate.acceptsSentence(digits = 8, segments = 2, weakSegments = 0, avgWordScore = -8.0),
        )
        assertFalse(
            "低于阈值丢弃",
            NineKeyQualityGate.acceptsSentence(digits = 8, segments = 2, weakSegments = 0, avgWordScore = -8.01),
        )
    }

    // ---- 真实词表：合法短句保留 -----------------------------------------

    @Test
    fun zheShiStillProducesLegitShortSentence() {
        val out = NineKeyDpAlternatives.sentences("943744", snapshot, charSource)
        assertTrue("943744（zheshi）应含「这是」，实际：$out", out.contains("这是"))
    }

    @Test
    fun zheShenKuaiLeSurvivesWithoutNonsenseSentences() {
        val out = NineKeyDpAlternatives.sentences("9437436582453", snapshot, charSource)
        for (bad in listOf("遮山镇快乐", "这深圳快乐", "遮山镇哭", "这时真苦")) {
            assertFalse("13 位输入不应产出「$bad」，实际：$out", out.contains(bad))
        }
        assertTrue("13 位输入仍应至少给出 1 条候选，实际：$out", out.isNotEmpty())
        assertTrue("整句候选不应超过 4 条，实际：$out", out.size <= 4)
        // 这道门只砍噪声，不砍词表里拼得通的整句：候选长度不能超过输入位数。
        assertTrue("整句长度不应超过输入位数，实际：$out", out.all { it.length <= 13 })
    }

    @Test
    fun longInitialsRunDoesNotLeakIndexJunk() {
        val words = NineKeyCandidateRules.candidatesFor(
            "94363342696645362",
            NineKeyTable.EMPTY,
            indexTable,
            englishTable,
            limit = 32,
            sentences = true,
            full = fullTable,
        )
        for (bad in listOf("我的化学浪漫", "小儿肝炎颗粒")) {
            assertFalse("长首字母串不应再出「$bad」，实际：$words", words.contains(bad))
        }
    }

    // ---- 真实词表：长串弱段整句被砍 -------------------------------------

    @Test
    fun longCharSoupIsDroppedByWeakSegmentGate() {
        // 只有 4 位 span 能查到一个单字：8 位 = 两个单字段，构成「段段合法、整句不通」的拼句。
        val chars: (String) -> List<String> = { span -> if (span == "5468") listOf("今") else emptyList() }
        val soup = NineKeyDpAlternatives.sentences(
            digits = "54685468",
            snapshot = NineKeyLexicon.Snapshot(
                NineKeyTable.EMPTY,
                NineKeyTable.EMPTY,
                NineKeyTable.EMPTY,
                NineKeyTable.EMPTY,
                NineKeyFull.EMPTY,
                NineKeyAll.EMPTY,
            ),
            charSource = chars,
        )
        assertTrue("8 位两个单字段的拼句应被质量门丢弃，实际：$soup", soup.isEmpty())

        // 同样的单字来源在 6 位短串上仍然保留：3 个单字段 = 今天气，短句合法。
        val shortChars: (String) -> List<String> = { span ->
            when (span) {
                "54" -> listOf("今")
                "68" -> listOf("天")
                "46" -> listOf("气")
                else -> emptyList()
            }
        }
        val short = NineKeyDpAlternatives.sentences(
            digits = "546846",
            snapshot = NineKeyLexicon.Snapshot(
                NineKeyTable.EMPTY,
                NineKeyTable.EMPTY,
                NineKeyTable.EMPTY,
                NineKeyTable.EMPTY,
                NineKeyFull.EMPTY,
                NineKeyAll.EMPTY,
            ),
            charSource = shortChars,
        )
        assertTrue("6 位里的单字拼句不应被误杀，实际：$short", short.isNotEmpty())
    }

    @Test
    fun longWordSentenceSurvivesAndLowAverageScoreIsDropped() {
        val full = NineKeyFull.parse(sequenceOf("5468=今天天气|jin'tian'tian'qi"))
        val snapshot = NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            full,
            NineKeyAll.EMPTY,
        )
        val kept = NineKeyDpAlternatives.sentences("54685468", snapshot, charSource = { emptyList() })
        assertEquals("两段词表词拼出的 8 位长句应保留", listOf("今天天气今天天气"), kept)

        val lowScore = NineKeyDpAlternatives.sentences(
            digits = "54685468",
            snapshot = snapshot,
            charSource = { emptyList() },
            wordScore = { -10.0 },
        )
        assertTrue("平均段分 -10 低于 -8.0，应整句丢弃，实际：$lowScore", lowScore.isEmpty())
    }

    // ---- 工具 -----------------------------------------------------------

    private fun assetsDir(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = File(dir, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        error("app/src/main/assets not found from ${System.getProperty("user.dir")}")
    }

    private fun loadTable(file: File): NineKeyTable {
        val entries = ArrayList<Pair<String, String>>()
        file.forEachLine { line ->
            if (line.isBlank() || line.startsWith("#")) return@forEachLine
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEachLine
            val digits = line.substring(0, eq)
            if (digits.length < 2 || digits.any { it !in '2'..'9' }) return@forEachLine
            line.substring(eq + 1).split('|')
                .filter { it.isNotBlank() }
                .forEach { word -> entries.add(digits to word) }
        }
        return NineKeyTable.of(entries.asSequence())
    }

    private fun loadCharSource(): (String) -> List<String> {
        val map = HashMap<String, MutableList<String>>()
        File(assets, "ninekey/t9-chars.tsv").forEachLine { line ->
            if (line.isBlank() || line.startsWith("#")) return@forEachLine
            val tab = line.indexOf('\t')
            if (tab > 0) {
                map.getOrPut(line.substring(0, tab)) { ArrayList() }.add(line.substring(tab + 1))
            }
        }
        val frozen = map.mapValues { it.value.toList() }
        return { code: String -> frozen[code].orEmpty() }
    }
}
