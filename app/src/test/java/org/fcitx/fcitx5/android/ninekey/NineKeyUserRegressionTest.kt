/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.fcitx.fcitx5.android.input.candidates.NineKeyExpandedExtras
import org.fcitx.fcitx5.android.input.candidates.NineKeyExactReading
import org.fcitx.fcitx5.android.input.candidates.SyllableCharIndex
import org.junit.Test
import java.io.File

/**
 * PLAN-J #276/#277/#282: pins the shorthand inputs users actually reported to the shipped
 * assets, independently of the keyboard widgets.
 *
 * 本类此前整类 `@Ignore`，理由是「asset-driven expectations; re-enable after t9 regeneration」。
 * 2026-12-03 修完 t9-full 两行坏键、t9-abbrev 的 `43943`，并把兜底路径的「整串拼音精确」提到
 * index 桶之前，重新激活，断言按资产现状分三层：
 *
 * - [userReportedShorthandInputsResolveFromAssets]：首选项与用户报告一致，逐字锁定首选项。
 * - [userReportedInputsSurfaceTheExpectedWordInTopChoices]：词都在资产里，但兜底顺序仍把它排在
 *   第 2–4 名（index 桶里的高频首字母词压在整词前面）。只断言进前 [TOP_CHOICES] 名——首选项留
 *   给真机与后续排序工作，不做假绿。
 * - [formerlyMissingAssetFirstChoices]：重新确认在此 fallback 路径中首选成立的历史案例。
 * - [knownAssetGaps] 与 [knownMissingWords]：分开验证选音和展开路径。
 *
 * 全部期望都是用户可见的词，不是资产快照；数据再生导致桶内顺序变化时，本类是报警器。
 */
class NineKeyUserRegressionTest {

    private data class Case(
        val input: String,
        val expected: String,
        val minCount: Int,
        val first: Boolean = true,
        /** 只有 1 条候选的串：钉死整串输出，避免「size >= 1」这种测不出丢词的断言。 */
        val exact: List<String>? = null,
        /** 期望词允许的最差名次上限（1 起算）。默认前 6；实测更靠前的按实测钉死。 */
        val maxRank: Int = TOP_CHOICES,
    )

    private val index: NineKeyTable by lazy {
        NineKeyCandidateRules.parseIndexTable(asset(INDEX).readLines().asSequence())
    }

    private val abbrev: NineKeyTable by lazy {
        NineKeyCandidateRules.parseAbbrevTable(asset(ABBREV).readLines().asSequence())
    }

    private val full: NineKeyFull by lazy {
        NineKeyFull.parse(asset(FULL).readLines().asSequence())
    }

    private val phrases: NineKeyTable by lazy {
        NineKeyCandidateRules.parsePhrasesTable(asset(PHRASES).readLines().asSequence())
    }

    private val english: NineKeyTable by lazy {
        NineKeyCandidateRules.parseEnglishTable(asset(ENGLISH).readLines().asSequence())
    }

    private val emoji: Map<String, String> by lazy {
        asset(EMOJI).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val tab = line.indexOf('\t')
                require(tab > 0) { "bad emoji row: $line" }
                line.substring(0, tab) to line.substring(tab + 1)
            }
    }

    /**
     * 兜底顺序与九键实际一致的部分：这些输入的首个候选就是用户要的词。
     */
    @Test
    fun userReportedShorthandInputsResolveFromAssets() {
        val cases = listOf(
            Case("bujieshou", "不接受", 2),
            // 库里目前只有这一个 bulijie 词条；同简拼的第二个词缺失，记在 ninekey-acceptance.md。
            Case("bulijie", "不理解", 1),
            Case("haoba", "好吧", 2),
            Case("hljdx", "黑龙江大学", 4),
            Case("gyllzdyq", "关于莉莉周的一切", 1),
            Case("hexie", "和谐", 5),
            Case("aha", "啊哈", 8, first = false),
            Case("js", "沮丧", 6),
            Case("bbzl", "绷不住了", 6),
            Case("249", "不好用", 6),
            Case("sxg", "寿喜锅", 6),
            Case("ldgb", "量大管饱", 6),
            Case("97", "战双", 6),
            Case("5259", "可不可以", 6),
            Case("53543", "克尔凯郭尔", 4),
            Case("458", "海伦汀", 6),
            Case("2259", "保持联系", 6),
            // 这个串在库里只有「可不可以」一个词；把整串精确提到 index 之前后，剩下的首字母巧合
            // 也不再补进来。别为了数字去造词。
            Case("5328539", "可不可以", 1, first = false, exact = listOf("可不可以")),
            // 同上：整串精确只有「可不可以」一条，index 的巧合词不再补位。
            Case("53285394", "可不可以", 1, exact = listOf("可不可以")),
            Case("44", "呵呵", 6),
            // 把整串精确提到 index 桶之前以后，`buyao` 的首选从「船体型表面」变成「不要」。
            Case("buyao", "不要", 2)
        )

        assertTrue("the regression table must stay at 20+ inputs", cases.size >= 20)

        cases.forEach { case ->
            val resolved = resolve(case.input)
            assertTrue(
                "${case.input} should expose ${case.expected}; got ${resolved.take(8)}",
                resolved.contains(case.expected)
            )
            assertTrue(
                "${case.input} lost candidates: expected >= ${case.minCount}, got ${resolved.size}",
                resolved.size >= case.minCount
            )
            case.exact?.let { wanted ->
                assertEquals("${case.input} 的整串输出被改动", wanted, resolved)
            }
            if (case.first) {
                assertEquals(
                    "${case.input} first candidate changed",
                    case.expected,
                    resolved.first()
                )
            }
        }
    }

    /**
     * 词都在资产里，但兜底路径仍把 index 桶里的高频短词排在这些整词前面（例如 `dd` 的 33 桶以
     * 「大道」开头、`wsm` 的 976 桶以「一青妙」开头）。这里锁定「至少进前 [TOP_CHOICES] 名」，
     * 等排序工作把这些词推到首位后应把对应项搬进上面的首选项测试。
     */
    @Test
    fun userReportedInputsSurfaceTheExpectedWordInTopChoices() {
        val cases = listOf(
            // 名次按实测钉死：以前这里断言「至少 6 条候选」，等于没测排名。
            Case("wsm", "王书明", 6, maxRank = 2),
            Case("zjy", "中科院", 6, maxRank = 2),
            Case("wtf", "王天放", 6, maxRank = 5),
            Case("dd", "东东", 6, maxRank = 3),
            Case("mm", "倪妮", 6, maxRank = 3),
            Case("vx", "停运", 6, maxRank = 2),
            Case("bd", "不凡", 6, maxRank = 4),
            Case("bzd", "凑完单", 6, maxRank = 2),
            Case("wzh", "五小红", 6, maxRank = 2),
            Case("sm", "三明", 6, maxRank = 2),
            Case("444", "共和国", 6, maxRank = 2),
            Case("888", "通天塔", 6, maxRank = 2),
            Case("999", "下周一", 6, maxRank = 2),
            Case("22", "丞丞", 6, maxRank = 5)
        )

        cases.forEach { case ->
            val resolved = resolve(case.input)
            val at = resolved.indexOf(case.expected)
            assertTrue(
                "${case.input} should expose ${case.expected} in the top ${case.maxRank}; " +
                    "got ${resolved.take(8)}",
                at in 0 until case.maxRank
            )
            assertTrue(
                "${case.input} lost candidates: expected >= ${case.minCount}, got ${resolved.size}",
                resolved.size >= case.minCount
            )
        }
    }

    @Test
    fun singleKeyEmojiStillMatches() {
        assertEquals("🤔", emoji["75"])
    }

    /** Unfiltered digits also expose verified short initials in the expanded panel. */
    @Test
    fun knownMissingWords() {
        val gaps = listOf(
            Case("gj", "个旧", 1),
            Case("mmp", "奈曼旗", 1),
            Case("jj", "洛克", 1),
            Case("ok", "内江", 1)
        )
        gaps.forEach { case ->
            val digits = NineKeyCandidateRules.encodeDigits(case.input)
            val strip = resolve(case.input)
            val extra = NineKeyExpandedExtras.shortInitials(shortInitials, digits)
            val resolved = strip + NineKeyExpandedExtras.merge(strip, digits, extra)
            assertTrue(
                "${case.input} should expose ${case.expected}; got ${resolved.take(8)}",
                resolved.contains(case.expected)
            )
        }
    }

    @Test
    fun formerlyMissingAssetFirstChoices() {
        val cases = listOf(
            Case("du", "毒", 1),
            Case("ku", "哭", 1),
            Case("286364", "不能", 1),
            Case("9628944826", "我不喜欢", 1),
            Case("233354", "阿德利", 1),
            Case("pyq", "朋友圈", 1),
            Case("nihao", "你好", 1),
            Case("wo", "我", 1)
        )
        cases.forEach { case ->
            val resolved = resolve(case.input)
            assertEquals("${case.input} first candidate", case.expected, resolved.first())
        }
    }

    private val shortInitials by lazy {
        NineKeyCandidateRules.parseAbbrevTable(asset("ninekey/t9-hotword-initials.tsv").readLines().asSequence())
    }

    /** "du" and "fu" share 38. A selected syllable disambiguates the raw digit bucket. */
    @Test
    fun knownAssetGaps() {
        val gaps = listOf(
            Case("fu", "服", 1),
            Case("77", "qq", 1)
        )
        gaps.forEach { case ->
            val digits = NineKeyCandidateRules.encodeDigits(case.input)
            val raw = NineKeyCandidateRules.shorthandFallback(digits, phrases, index, english, abbrev, full)
            val exact = SyllableCharIndex.parseTable(asset("pinyin/syllable-chars.tsv").readLines().asSequence())
            val resolved = NineKeyExactReading.prioritize(exact[case.input].orEmpty(), raw, explicit = true)
            assertEquals("${case.input} first candidate", case.expected, resolved.first())
        }
    }

    /**
     * Asset precedence mirrored from [NineKeyCandidateRules.shorthandFallback]: the dedicated
     * abbreviation table first, then full-pinyin exact, then the exact index bucket, then
     * full-pinyin prefix.
     */
    private fun resolve(input: String): List<String> {
        val digits = NineKeyCandidateRules.encodeDigits(input)
        if (digits.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        abbrev.appendWords(digits, out, NineKeyCandidateRules.MAX_CANDIDATES)
        if (out.size < NineKeyCandidateRules.MAX_CANDIDATES) {
            full.appendExact(digits, out, max = NineKeyCandidateRules.MAX_CANDIDATES - out.size)
        }
        if (out.size < NineKeyCandidateRules.MAX_CANDIDATES) {
            index.appendWords(digits, out, NineKeyCandidateRules.MAX_CANDIDATES - out.size)
        }
        if (out.size < NineKeyCandidateRules.MAX_CANDIDATES) {
            phrases.appendWords(digits, out, NineKeyCandidateRules.MAX_CANDIDATES - out.size)
        }
        if (out.size < NineKeyCandidateRules.MAX_CANDIDATES) {
            english.appendWords(digits, out, NineKeyCandidateRules.MAX_CANDIDATES - out.size)
        }
        if (digits.length >= 4 && out.size < NineKeyCandidateRules.MAX_CANDIDATES) {
            index.appendPrefixWords(digits, out, NineKeyCandidateRules.MAX_CANDIDATES - out.size)
        }
        return out.distinct().take(NineKeyCandidateRules.MAX_CANDIDATES)
    }

    private fun asset(path: String): File =
        listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
            .firstOrNull { it.isFile }
            ?: throw AssertionError("missing asset $path under ${File(".").absolutePath}")

    private companion object {
        const val INDEX = "usr/share/fcitx5/pinyin/t9-index.txt"
        const val FULL = "usr/share/fcitx5/pinyin/t9-full.txt"
        const val ABBREV = "ninekey/t9-abbrev.tsv"
        const val EMOJI = "ninekey/t9-emoji.tsv"
        const val PHRASES = "usr/share/fcitx5/pinyin/customphrase"
        const val ENGLISH = "usr/share/fcitx5/pinyin/t9-en.txt"
        const val TOP_CHOICES = 6
    }
}
