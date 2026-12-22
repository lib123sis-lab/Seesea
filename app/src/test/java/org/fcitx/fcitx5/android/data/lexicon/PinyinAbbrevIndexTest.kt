/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.lexicon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * 一.1 26 键简拼索引单测。
 *
 * 不依赖 Android：解析、匹配、排序、门槛全部是纯 Kotlin；最后用真实 asset 做一次 golden 检查
 * （asset 不在测试工作目录时跳过，不把缺文件误报成红测）。
 */
class PinyinAbbrevIndexTest {
    @Test fun realSpellingsPreserveCompetingReadings() {
        val assets = java.io.File("src/main/assets")
        val base = assets.resolve("pinyin/abbrev-letters.tsv").useLines { PinyinAbbrevIndex.parse(it) }
        val merged = assets.resolve("lexicon/readings.tsv").useLines {
            PinyinAbbrevIndex.withDailyPhrases(base, it)
        }
        for ((code, word) in mapOf("gj" to "个旧", "nmq" to "奈曼旗", "zky" to "中科院",
            "wtf" to "王天放", "kekge" to "克尔凯郭尔")) {
            val matches = merged[code].orEmpty().take(PinyinAbbrevIndex.MAX_CANDIDATES)
            check(matches.any { it.word == word }) { "$code missing $word in $matches" }
        }
        check(merged.getValue("gj").first().word == "公交")
    }


    private fun entries(vararg pairs: Pair<String, List<Pair<String, Float>>>): Map<String, List<PinyinAbbrevIndex.Entry>> =
        pairs.associate { (key, list) ->
            key to list.map { PinyinAbbrevIndex.Entry(it.first, it.second) }
        }

    @Before
    fun setUp() {
        PinyinAbbrevIndex.clear()
    }

    @Test
    fun parsesTabSeparatedRowsAndSkipsMalformedLines() {
        val parsed = PinyinAbbrevIndex.parse(
            sequenceOf(
                "zgdx\t中国电信\t1000",
                "nb\t牛逼\t1000",
                "",
                "onlytwo\t字段不足",
                "badscore\t坏分数\tnot-a-number",
                "  Nb \t 牛逼 \t 657 ",
            )
        )
        assertEquals(setOf("zgdx", "nb"), parsed.keys)
        assertEquals(listOf("中国电信"), parsed.getValue("zgdx").map { it.word })
        assertEquals(1000f, parsed.getValue("zgdx").single().score, 0.001f)
        // 同一缩写出现两次：都保留，分数高的在前
        assertEquals(listOf("牛逼", "牛逼"), parsed.getValue("nb").map { it.word })
        assertEquals(listOf(1000f, 657f), parsed.getValue("nb").map { it.score })
    }

    @Test
    fun dailyPhrasesAddOnlyValidatedWholeInitialsWithoutDisplacingExistingEntries() {
        val base = entries("kybwm" to listOf("可以帮我吗" to 1000f))
        val augmented = PinyinAbbrevIndex.withDailyPhrases(base, sequenceOf(
            "词语\t拼音\t类别",
            "可以帮我吗\tke'yi'bang'wo'ma\t日常交流",
            "你到哪里了\tni'dao'na'li'le\t日常交流",
            "你到哪里了\tni'dao'na'li'le\t日常交流",
            "谢谢你\txie'xie'ni\t日常交流",
            "你到哪里了\tni'dao'na'li\t缺读音",
            "你到哪里了\tn1'dao'na'li'le\t坏读音",
        ))
        assertEquals(setOf("kybwm", "ndnll"), augmented.keys)
        assertEquals(base.getValue("kybwm"), augmented.getValue("kybwm"))
        assertEquals(listOf("你到哪里了"), augmented.getValue("ndnll").map { it.word })
    }

    @Test
    fun installSortsDescendingAndHonoursMax() {
        PinyinAbbrevIndex.install(
            entries(
                "abc" to listOf(
                    "低" to 1f,
                    "高" to 1000f,
                    "中" to 500f,
                    "四" to 400f,
                    "五" to 300f,
                    "六" to 200f,
                    "七" to 100f,
                    "八" to 90f,
                    "九" to 80f,
                )
            )
        )
        val top = PinyinAbbrevIndex.candidates("abc")
        assertEquals(PinyinAbbrevIndex.MAX_CANDIDATES, top.size)
        assertEquals("高", top.first().first)
        assertEquals(1000f, top.first().second, 0.001f)
        // 降序
        assertEquals(top.map { it.second }, top.map { it.second }.sortedDescending())
        assertEquals(listOf("高", "中"), PinyinAbbrevIndex.candidates("abc", max = 2).map { it.first })
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("abc", max = 0))
    }

    @Test
    fun zgdxHitsChinaTelecomAndIsCaseInsensitive() {
        PinyinAbbrevIndex.install(entries("zgdx" to listOf("中国电信" to 1000f)))
        assertEquals(listOf("中国电信" to 1000f), PinyinAbbrevIndex.candidates("zgdx"))
        assertEquals(listOf("中国电信" to 1000f), PinyinAbbrevIndex.candidates("ZGDX"))
        assertEquals(listOf("中国电信" to 1000f), PinyinAbbrevIndex.candidates(" ZgDx "))
    }

    @Test
    fun unknownOrIneligibleInputDoesNotMisfire() {
        PinyinAbbrevIndex.install(entries("zgdx" to listOf("中国电信" to 1000f)))
        // 词表里没有
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zzzz"))
        // 前缀不匹配，只做精确匹配
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zgd"))
        // 1 个字母、7 个字母、非纯字母都不合格
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("z"))
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("abcdefg"))
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zg dx"))
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zgdx1"))
    }

    @Test
    fun eligibilityAndEngineGate() {
        assertTrue(PinyinAbbrevIndex.isEligible("ab"))
        assertTrue(PinyinAbbrevIndex.isEligible("ABCDEF"))
        assertTrue(PinyinAbbrevIndex.isEligible("  zgdx  "))
        assertFalse(PinyinAbbrevIndex.isEligible("a"))
        assertFalse(PinyinAbbrevIndex.isEligible("abcdefg"))
        assertFalse(PinyinAbbrevIndex.isEligible(""))
        assertFalse(PinyinAbbrevIndex.isEligible("ni hao"))

        assertTrue(PinyinAbbrevIndex.shouldQuery("zgdx", engineCandidates = 0))
        assertTrue(PinyinAbbrevIndex.shouldQuery("zgdx", PinyinAbbrevIndex.ENGINE_ENOUGH - 1))
        assertFalse(PinyinAbbrevIndex.shouldQuery("zgdx", PinyinAbbrevIndex.ENGINE_ENOUGH))
        assertFalse(PinyinAbbrevIndex.shouldQuery("z", engineCandidates = 0))
    }

    @Test
    fun notLoadedMeansEmptyAndClearReleases() {
        assertFalse(PinyinAbbrevIndex.isLoaded())
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zgdx"))
        PinyinAbbrevIndex.install(entries("zgdx" to listOf("中国电信" to 1000f)))
        assertTrue(PinyinAbbrevIndex.isLoaded())
        PinyinAbbrevIndex.clear()
        assertFalse(PinyinAbbrevIndex.isLoaded())
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zgdx"))
    }

    @Test
    fun realAssetContainsAcceptanceRows() {
        val asset = File("src/main/assets/pinyin/abbrev-letters.tsv")
        assumeTrue("abbrev asset not found at ${asset.absolutePath}", asset.isFile)
        val lines = asset.readLines()
        assertTrue("asset looks empty: ${lines.size} lines", lines.size >= 5000)
        PinyinAbbrevIndex.install(PinyinAbbrevIndex.parse(lines.asSequence()))
        assertTrue(PinyinAbbrevIndex.isLoaded())

        // 一.1 验收：zgdx → 中国电信，nb → 牛逼
        assertTrue(
            "zgdx must hit 中国电信, got ${PinyinAbbrevIndex.candidates("zgdx")}",
            PinyinAbbrevIndex.candidates("zgdx").any { it.first == "中国电信" }
        )
        assertTrue(
            "nb must hit 牛逼, got ${PinyinAbbrevIndex.candidates("nb")}",
            PinyinAbbrevIndex.candidates("nb").any { it.first == "牛逼" }
        )
        // 大小写不敏感
        assertEquals(
            PinyinAbbrevIndex.candidates("zgdx"),
            PinyinAbbrevIndex.candidates("ZGDX")
        )
        // 全拼不当作缩写返回（15 个字母超出 2–6 门槛）
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zhongguodianxin"))
        // 每条结果都按分数降序
        val zgdx = PinyinAbbrevIndex.candidates("zgdx")
        assertEquals(zgdx.map { it.second }, zgdx.map { it.second }.sortedDescending())
    }

    // ---- 伪字护栏：缩写命中的词不能比缩写本身更长 ----

    @Test
    fun pseudoWordsLongerThanTheAbbreviationAreDropped() {
        PinyinAbbrevIndex.install(entries("bsh" to listOf("不是很理解啊" to 1000f)))
        assertFalse(PinyinAbbrevIndex.keepsWord("bsh", "不是很理解啊"))
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("bsh"))
    }

    @Test
    fun equalLengthAbbreviationsSurviveTheGuard() {
        PinyinAbbrevIndex.install(
            entries(
                "zgdx" to listOf("中国电信" to 1000f),
                "nb" to listOf("牛逼" to 900f),
                "zg" to listOf("中国" to 800f),
            )
        )
        assertEquals(listOf("中国电信" to 1000f), PinyinAbbrevIndex.candidates("zgdx"))
        assertEquals(listOf("牛逼" to 900f), PinyinAbbrevIndex.candidates("nb"))
        assertEquals(listOf("中国" to 800f), PinyinAbbrevIndex.candidates("zg"))
        assertTrue(PinyinAbbrevIndex.keepsWord("zgdx", "中国电信"))
        assertTrue(PinyinAbbrevIndex.keepsWord("abc", "中"))
    }

    @Test
    fun shortAbbreviationKeepsSingleCharactersButDropsLongerWords() {
        PinyinAbbrevIndex.install(
            entries("ab" to listOf("中国人" to 300f, "中国" to 200f, "中" to 100f))
        )
        assertEquals(
            listOf("中国" to 200f, "中" to 100f),
            PinyinAbbrevIndex.candidates("ab")
        )
    }

    @Test
    fun sixLetterBoundaryKeepsOnlyEqualLengthWords() {
        PinyinAbbrevIndex.install(
            entries("csgjjc" to listOf("长水国际机场" to 900f, "长水国际机场站" to 800f))
        )
        assertEquals(listOf("长水国际机场" to 900f), PinyinAbbrevIndex.candidates("csgjjc"))

        // 少一个字母时，同一个六字词就超长了
        PinyinAbbrevIndex.install(entries("csgjj" to listOf("长水国际机场" to 900f)))
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("csgjj"))
    }

    @Test
    fun guardRunsBeforeTheCandidateCap() {
        // 八条高分伪字 + 一条合法的短词：先截断再过滤会把短词挤掉，候选条会空。
        val pseudo = (1..8).map { "长词第${it}号" to (1000f - it) }
        PinyinAbbrevIndex.install(entries("abc" to pseudo + ("中" to 1f)))
        assertEquals(listOf("中" to 1f), PinyinAbbrevIndex.candidates("abc"))
    }

    @Test
    fun realAssetResolvesSixLetterKongfuziJiushuwang() {
        // 用户回归：26 键打 kfzjsw 必须能出「孔夫子旧书网」。
        // 6 字母键在 2–6 的资格区间内，词长 6 也满足「字数 ≤ 字母数」的护栏，
        // 因此链路本身不需要放宽上限；只需要数据侧在 abbrev-letters.tsv 里有这一行。
        val asset = File("src/main/assets/pinyin/abbrev-letters.tsv")
        assumeTrue("abbrev asset not found at ${asset.absolutePath}", asset.isFile)
        PinyinAbbrevIndex.install(PinyinAbbrevIndex.parse(asset.readLines().asSequence()))
        val hits = PinyinAbbrevIndex.candidates("kfzjsw")
        assertTrue(
            "kfzjsw must hit 孔夫子旧书网, got $hits",
            hits.any { it.first == "孔夫子旧书网" }
        )
        // 数据重生成后同键下可能有多条、顺序也可能变；这里只断言包含，不锁顺序。
        assertTrue(PinyinAbbrevIndex.isEligible("kfzjsw"))
        assertEquals(hits, PinyinAbbrevIndex.candidates("KFZJSW"))
    }

    @Test
    fun blankInputAndMissingTableNeverBreak() {
        PinyinAbbrevIndex.install(emptyMap())
        assertTrue(PinyinAbbrevIndex.isLoaded())
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("zgdx"))
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates(""))
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates(" z "))
        PinyinAbbrevIndex.clear()
        assertEquals(emptyList<Pair<String, Float>>(), PinyinAbbrevIndex.candidates("nb"))
    }
}
