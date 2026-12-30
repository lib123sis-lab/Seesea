/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyAllBinaryShardSource
import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalQuerySource
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyCharacters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.fcitx.fcitx5.android.input.candidates.PackedReadings
import java.io.File

/**
 * 三.9-a golden cases: the first candidate users see for 30 nine-key inputs.
 *
 * Keep the original raw-index checks for backwards compatibility.
 * Evaluate curated initials via the same query source and packed dictionary as the app.
 */
class NineKeyGoldenCasesTest {
    @Test fun clausesRequireCompatiblePredicatesAndAllDigits() {
        fun words(text: String) = org.fcitx.fcitx5.android.input.candidates.NineKeyClause.lookup(
            NineKeyCandidateRules.encodeDigits(text))
        assertTrue("感谢大家明天帮忙分析问题" in words("ganxiedajiamingtianbangmangfenxiwenti"))
        assertTrue("我们周末上午动身去车站" in words("womenzhoumoshangwudongshenquchezhan"))
        assertTrue(words("womenzhoumoshangwudongshenquwenti").isEmpty())
        assertTrue("他们打算休息" in words("tamendasuanxiuxi"))
        assertTrue("请您检查那份报告" in words("qingninjianchanafenbaogao"))
        assertTrue(words("qingnixiugaigongyuan").isEmpty())
        assertTrue(words("tamendasuanxiuxi9").isEmpty())
        assertTrue("金条禾苗" !in words("jintianhenhao"))
    }


    private data class Case(val input: String, val expected: String)

    private val cases = listOf(
        // --- the 11 cases from the 2026-11-25 acceptance list ---
        Case("hebei", "河北"),
        Case("weixin", "微信"),
        Case("zhongyu", "终于"),
        Case("zhongguo", "中国"),
        Case("kym", "可以吗"),
        Case("zgdx", "中国电信"),
        Case("haoba", "好吧"),
        Case("shandong", "山东"),
        Case("taobao", "淘宝"),
        Case("hexie", "和谐"),
        // --- 19 more common inputs that currently pass on the production order ---
        Case("bujieshou", "不接受"),
        Case("bulijie", "不理解"),
        Case("hljdx", "黑龙江大学"),
        Case("js", "沮丧"),
        Case("bbzl", "绷不住了"),
        Case("sxg", "寿喜锅"),
        Case("ldgb", "量大管饱"),
        Case("97", "战双"),
        Case("458", "海伦汀"),
        Case("5259", "可不可以"),
        Case("2259", "保持联系"),
        Case("wsm", "王书明"),
        Case("gg", "呵呵"),
        Case("249", "不好用"),
        Case("5328539", "可不可以"),
        Case("444", "共和国"),
        Case("888", "通天塔"),
        Case("999", "下周一"),
        Case("cg", "啊哈"),
        Case("bzd", "凑完单"),
        Case("buyao", "不要"),
        Case("gyllzdyq", "关于莉莉周的一切")
    )

    private val source by lazy {
        val curated = asset("lexicon/readings.tsv").useLines(block = SeeseaLexicon::parse)
        val packed = asset("lexicon/full.slx").inputStream().use(PackedReadings::read)
        val currentFull = NineKeyFull.fromPacked(packed, curated)
        val chars = NineKeyCharacters.forTests(asset("ninekey/t9-chars.tsv").useLines { rows ->
            rows.filter { it.contains('\t') }.groupBy({ it.substringBefore('\t') }, { it.substringAfter('\t') })
        })
        val snapshot = NineKeyLexicon.Snapshot(
            NineKeyTable.of(NineKeyCandidateRules.phrasePairs(asset("usr/share/fcitx5/pinyin/customphrase").readLines().asSequence(), 2) +
                NineKeyCandidateRules.commonPairs(asset("ranking/common-phrases.tsv").readLines().asSequence())),
            index, asset("usr/share/fcitx5/pinyin/t9-en.txt").useLines(block = NineKeyCandidateRules::parseEnglishTable),
            asset("ninekey/t9-abbrev.tsv").useLines(block = NineKeyCandidateRules::parseAbbrevTable), currentFull, all,
            asset("ninekey/t9-hotword-initials.tsv").useLines(block = NineKeyCandidateRules::parseAbbrevTable))
        NineKeyLocalQuerySource({ snapshot }, NineKeyCandidateRules::encodeDigits, { chars })
    }

    @Test
    fun replayTypedDigitsWithoutSeedingExpectedWords() {
        var total = 0
        var top = 0
        var firstPage = 0
        var recalled = 0
        var presses = 0
        asset("eval/golden-candidates.tsv").forEachLine { line ->
            val cols = line.split('\t')
            val keys = cols.first()
            val digits = NineKeyCandidateRules.encodeDigits(keys)
            if (digits.length >= NineKeyCandidateRules.MIN_DIGITS && keys.all { it in 'a'..'z' }) {
                var result = emptyList<String>()
                for (size in NineKeyCandidateRules.MIN_DIGITS..digits.length) {
                    result = source.query(digits.take(size), null, 32).map { it.text }
                    presses++
                }
                val rank = result.indexOf(cols[1])
                if (rank < 0) println("MISSING\t$keys\t$digits\t${cols[1]}\t${cols.last()}\t${result.take(3)}")
                total++
                if (rank == 0) top++
                if (rank in 0..4) firstPage++
                if (rank >= 0) recalled++
            }
        }
        println("TYPED_REPLAY total=$total presses=$presses top=$top top5=$firstPage top32=$recalled")
        check(total >= 2113 && recalled >= 2092 && firstPage >= 2035 && top >= 1868)
    }

    @Test
    fun goldenFirstChoice() {
        assertTrue("the golden table must cover >= 30 inputs", cases.size >= 30)
        val failures = ArrayList<String>()
        cases.forEach { case ->
            val resolved = resolve(case.input)
            if (resolved.firstOrNull() != case.expected) {
                failures += "${case.input}: want=${case.expected} first=${resolved.firstOrNull()} top=${resolved.take(8)}"
            }
        }
        assertTrue("golden first-choice mismatches:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * 2026-12-03 复核：这个用例**已经能过**（豫章故郡 由整词 shard 提供），所以它是启用状态；
     * 原来的注释写成「资产里根本没有、等重新生成后启用」是过期描述，已改正。
     */
    @Test
    fun pendingAssetGap() {
        val resolved = resolve("989426448586")
        println("PENDING 989426448586 -> top=${resolved.take(8)}")
        assertEquals("豫章故郡", resolved.firstOrNull())
    }

    @Test
    fun confirmedInitialsRankFirst() {
        val gaps = listOf(
            Case("53543", "克尔凯郭尔"),
            Case("zky", "中科院"),
            Case("gj", "个旧"),
            Case("kdj", "客单价"),
            Case("wa", "晚安"),
            Case("nmq", "奈曼旗"),
            Case("wtf", "王天放")
        )
        gaps.forEach { case ->
            val resolved = source.query(NineKeyCandidateRules.encodeDigits(case.input), null, 32).map { it.text }
            println("RANKING ${case.input} -> want=${case.expected} first=${resolved.firstOrNull()}")
            assertEquals("${case.input} first candidate", case.expected, resolved.firstOrNull())
        }
    }

    // Historical raw tables only. This path excludes curated initials and personal learning.
    private fun resolve(input: String): List<String> {
        val digits = NineKeyCandidateRules.encodeDigits(input)
        if (digits.length < NineKeyCandidateRules.MIN_DIGITS) return emptyList()
        val out = ArrayList<String>(64)
        full.appendExact(digits, out, null, NineKeyCandidateRules.MAX_CANDIDATES)
        index.appendWords(digits, out, NineKeyCandidateRules.MAX_CANDIDATES)
        if (digits.length >= 4) {
            full.appendPrefix(digits, out, null, NineKeyCandidateRules.MAX_CANDIDATES)
        }
        all.appendPrefix(digits, out, NineKeyCandidateRules.MAX_CANDIDATES)
        return out.distinct()
    }

    private val index: NineKeyTable by lazy {
        NineKeyCandidateRules.parseIndexTable(asset(INDEX).readLines().asSequence())
    }

    private val full: NineKeyFull by lazy {
        NineKeyFull.parse(asset(FULL).readLines().asSequence())
    }

    private val all: NineKeyAll by lazy {
        val indexTable = requireNotNull(
            NineKeyAllIndex.parse(asset(ALL_INDEX).readLines().asSequence())
        ) { "t9-all.idx must parse" }
        val container = asset(ALL_DATA).readBytes()
        val source = object : NineKeyAllBinaryShardSource {
            override fun bytes(offset: Long, length: Int): ByteArray {
                val start = offset.toInt()
                return container.copyOfRange(start, start + length)
            }
        }
        NineKeyAll.forBinaryShards(indexTable, source)
    }

    private fun asset(path: String): File =
        listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
            .firstOrNull { it.isFile }
            ?: throw AssertionError("missing asset $path under ${File(".").absolutePath}")

    private companion object {
        const val INDEX = "usr/share/fcitx5/pinyin/t9-index.txt"
        const val FULL = "usr/share/fcitx5/pinyin/t9-full.txt"
        const val ALL_INDEX = "usr/share/fcitx5/pinyin/t9-all.idx"
        const val ALL_DATA = "usr/share/fcitx5/pinyin/t9-all.t9a"
    }
}
