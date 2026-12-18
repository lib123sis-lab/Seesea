/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 读音形状校验：`bushihenlijie` 不能把「不是很理解啊」带进候选条。
 *
 * 用真实 asset（`app/src/main/assets`）加载 t9-full / t9-index，再加几条合成词条覆盖
 * 「词表里有读音」和「词表里没读音」两条分支。
 */
class NineKeyReadingShapeTest {

    private val assets: File by lazy { assetsDir() }

    private val full: NineKeyFull by lazy {
        val pinyin = File(assets, "usr/share/fcitx5/pinyin")
        NineKeyFull.parse(File(pinyin, "t9-full.txt").readLines().asSequence())
    }

    private val index: NineKeyTable by lazy {
        loadTable(File(File(assets, "usr/share/fcitx5/pinyin"), "t9-index.txt"))
    }

    private val snapshot: NineKeyLexicon.Snapshot by lazy {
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

    @Before
    fun setUp() {
        DebugBus.clear()
        NineKeyReadingShape.resetDiagnosticsForTesting()
    }

    @Test
    fun wholeRunWordPassesItsOwnReading() {
        // t9-full 里有读音的词：28744436 = 不是很 | bu'shi'hen。
        val verdict = NineKeyReadingShape.check("不是很", "28744436", full)
        assertEquals(NineKeyReadingShape.Verdict.EXACT, verdict)
    }

    @Test
    fun trailingAWordCannotTakeTheWholeRun() {
        // 「不是很理解啊」不在 t9-full 里，读音查不到；只能靠「字数 ≠ 数字数」把它挡在 13 位
        // 整句串外（同样的词挂在它自己的 6 位简拼键 274552 下是合法的，见下一个用例）。
        assertNull(NineKeyReadingShape.fullDigits("不是很理解啊", full))
        assertEquals(
            NineKeyReadingShape.Verdict.REJECT,
            NineKeyReadingShape.check("不是很理解啊", RUN, full)
        )
        assertFalse(NineKeyReadingShape.allowsExact("不是很理解啊", RUN, full))
    }

    @Test
    fun trailingAWordStillPassesItsOwnInitialsKey() {
        // 读音缺失时的整段合法路径：字数 == 数字数，即 t9-index 的「一字一码」形状。
        assertEquals(
            NineKeyReadingShape.Verdict.UNKNOWN,
            NineKeyReadingShape.check("不是很理解啊", "274552", full)
        )
        assertTrue(NineKeyReadingShape.allowsExact("不是很理解啊", "274552", full))
    }

    @Test
    fun boundaryCompletionIsRejectedOnLongRuns() {
        // 13 位正好停在 不/是/很/理/解 的音节边界，再补一个整音节就是「凑句子」。
        assertFalse(NineKeyReadingShape.allowsPrefix("不是很理解啊", RUN, full))
    }

    @Test
    fun partialSyllableCompletionIsStillAllowed() {
        // `644` = ni + h，`hao` 只敲到 h，这是正常的前缀补全。
        assertTrue(NineKeyReadingShape.allowsPrefix("你好", "644", full))
    }

    @Test
    fun shortRunsKeepWordCompletion() {
        // 只敲 1 个音节时，词补全（`wo` → 我想）必须保留。
        assertTrue(NineKeyReadingShape.allowsPrefix("我想", "96", full))
    }

    @Test
    fun unknownReadingFallsBackToWordLength() {
        // 读音查不到时：整段命中要求「字数 == 数字数」（t9-index 的形状），前缀查表放宽到
        // 「字数 ≥ 数字数」，非汉字沿用「字数 ≤ 数字数」。
        assertEquals(
            NineKeyReadingShape.Verdict.REJECT,
            NineKeyReadingShape.check("鿿鿿", "2", null)
        )
        assertEquals(
            NineKeyReadingShape.Verdict.UNKNOWN,
            NineKeyReadingShape.check("鿿鿿鿿鿿", "2222", null)
        )
        assertEquals(
            NineKeyReadingShape.Verdict.UNKNOWN,
            NineKeyReadingShape.check("鿿鿿", "22", null, prefix = true)
        )
    }

    @Test
    fun unknownReadingIsReportedOnceThroughDebugBus() {
        NineKeyReadingShape.check("鿿鿿", "2", null)
        NineKeyReadingShape.check("鿿鿿", "2", null)
        val hits = DebugBus.snapshot(64).count { it.tag == NineKeyReadingShape.TAG }
        assertEquals(1, hits)
    }

    @Test
    fun dpRunDropsTheTrailingPhantomSyllable() {
        val segments = NineKeyDpSegmenter.segment(RUN, snapshot, charSource)
        assertTrue("分段器必须为该串产出分段，否则本测试什么都没验", segments.isNotEmpty())
        assertEquals(RUN, NineKeyDpSegmenter.coveredDigits(segments))
        val sentence = NineKeyDpSegmenter.sentence(segments)
        assertTrue("句子不应为空", sentence.isNotEmpty())
        assertFalse("尾部幽灵音节「啊」不应进句子", sentence.contains("啊"))
    }

    @Test
    fun dpStillResolvesAPlainSentence() {
        val segments = NineKeyDpSegmenter.segment("9694264244326", snapshot, charSource)
        assertEquals("我想吃饭", NineKeyDpSegmenter.sentence(segments))
    }

    @Test
    fun fullTablePrefixSkipsBoundaryCompletion() {
        val synthetic = NineKeyFull.parse(
            sequenceOf(
                "28744436545432=不是很理解啊|bu'shi'hen'li'jie'a",
                "2874443654543=不是很理解|bu'shi'hen'li'jie",
                "53285394=可不可以|ke'bu'ke'yi"
            )
        )
        val exact = ArrayList<String>()
        synthetic.appendPrefix("2874443654543", exact, null, 8)
        assertFalse(exact.contains("不是很理解啊"))

        val partial = ArrayList<String>()
        synthetic.appendPrefix("5328539", partial, null, 8)
        assertTrue(partial.contains("可不可以"))
    }

    @Test
    fun indexHitIsFilteredBeforeItReachesTheStrip() {
        val words = ArrayList<String>(16)
        index.appendWords("274552", words, 16)
        assertTrue(words.contains("不是很理解啊"))
        NineKeyReadingShape.keepExact(words, RUN, full)
        assertFalse(words.contains("不是很理解啊"))
    }

    @Test
    fun abbreviationOnlyWordsYieldWhenTheRunAlsoReadsAsFullPinyin() {
        // 用户实测：`haoba`(42622) 左栏第三个是「还不明白吧」（hbmbb 的简拼码）。
        // 同一格 full 表能读成 好吧（hao'ba），首字母伪词必须让位；2 字词由 full 层提供。
        val fullWords = ArrayList<String>(8)
        full.appendExact("42622", fullWords, null, 8)
        assertTrue(fullWords.contains("好吧"))

        val words = ArrayList<String>(16)
        index.appendWords("42622", words, 16)
        assertTrue(words.contains("还不明白吧"))
        NineKeyReadingShape.keepExact(words, "42622", full)
        assertFalse(words.contains("还不明白吧"))
        assertTrue(words.none { it.length > 2 })
    }

    @Test
    fun initialsOnlyRunStillKeepsItsAbbreviationWord() {
        // 274552 在 full 表没有整串读音，只是首字母码：这里不能套用「字数 × 2 > 位数」的规则，
        // 否则简拼用户（bshlja → 274552）会失去唯一能命中的词。
        val words = ArrayList<String>(16)
        index.appendWords("274552", words, 16)
        NineKeyReadingShape.keepExact(words, "274552", full)
        assertTrue(words.contains("不是很理解啊"))
    }

    private companion object {
        /** `bushihenlijie` 的九键数字码。 */
        const val RUN = "2874443654543"
    }

    @Test
    fun dpKeepsPrefixAndCharPathsInSeparateStates() {
        // red-tests 审计 1：状态是 (pos, used)，`chosen` 必须按 used 分槽。这里让一条 7 位串
        // 只能由「1 段前缀（吃 4 位）+ 3 位逐字」覆盖，若 chosen 还按终点单槽存，回溯会取到别的
        // used 的 segment，coveredDigits 对不上就整条丢掉。
        val digits = "5328" + "222"
        val all = NineKeyAll.parse(sequenceOf("5328539=可不可以"))
        val chars = mapOf("222" to listOf("啊"), "2" to listOf("啊"))
        val snapshot = NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyFull.EMPTY,
            all,
        )
        val segments = NineKeyDpSegmenter.segment(
            digits,
            snapshot,
            { code -> chars[code].orEmpty() },
            NineKeyDpSegmenter.Options(maxPrefixSegments = 1, maxSegments = 8),
        )
        assertTrue("expected a cover, got $segments", segments.isNotEmpty())
        assertEquals(digits, segments.joinToString("") { it.digits })
        assertEquals(1, segments.count { it.source == NineKeyDpSegmenter.Source.PREFIX })
    }

    @Test
    fun abbrevSegmentScoresByDigitsConsumed() {
        // red-tests 审计 2：abbrev 段得分必须是 abbrevScore × 位数，而不是裸的 abbrevScore。
        val digits = "2874443654543"
        val abbrev = NineKeyTable.of(mapOf(digits to listOf("不是很理解")))
        val snapshot = NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            abbrev,
            NineKeyFull.EMPTY,
            NineKeyAll.EMPTY,
        )
        val segments = NineKeyDpSegmenter.segment(digits, snapshot, { emptyList() })
        assertEquals(1, segments.size)
        assertEquals(NineKeyDpSegmenter.Source.ABBREV, segments[0].source)
        assertTrue(
            "abbrev score must scale with digits, was ${segments[0].score}",
            segments[0].score > 1.0,
        )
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
