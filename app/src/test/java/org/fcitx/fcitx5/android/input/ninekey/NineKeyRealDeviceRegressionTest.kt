/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 真机九键反馈的回归规格（先红后绿）。
 *
 * 直接读仓库里的真实资产，复刻候选条的组合顺序：
 * 1. [NineKeyDpWiring.sentences] 的整句候选（最多 3 条）排在最前；
 * 2. [NineKeyCandidateRules.candidatesFor] 的逐词候选跟在后面；
 * 3. 合并后去重，候选条上限 30（这里取 32 以覆盖边界）。
 *
 * 数据与排序还没补齐时这些用例会失败——失败即规格，修好后不应再改断言。
 */
class NineKeyRealDeviceRegressionTest {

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

    /** `xs` 在真实输入法里是 🤣：`SystemPhraseDefaults.EmojiAbbreviations` 的第二槽。 */
    private val phrases: NineKeyTable by lazy {
        NineKeyTable.of(sequenceOf(NineKeyCandidateRules.encodeDigits("xs") to "🤣"))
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

    private fun strip(digits: String): List<String> {
        val sentences = NineKeyDpWiring.sentences(digits, snapshot, charSource).sentences
        val words = NineKeyCandidateRules.candidatesFor(
            digits,
            phrases,
            indexTable,
            englishTable,
            limit = 32,
            sentences = true,
            full = fullTable,
        )
        return (sentences + words).distinct()
    }

    private fun assertFirst(digits: String, expected: String) {
        val out = strip(digits)
        assertTrue(
            "$digits 的首个候选应为「$expected」，实际：$out",
            out.firstOrNull() == expected,
        )
    }

    private fun assertTopContains(digits: String, expected: String) {
        val out = strip(digits)
        assertTrue(
            "$digits 的前三个候选应含「$expected」，实际：$out",
            out.take(3).contains(expected),
        )
    }

    private fun assertAnywhere(digits: String, expected: String) {
        val out = strip(digits)
        assertTrue("$digits 的候选应含「$expected」，实际：$out", out.contains(expected))
    }

    private fun assertNoNumericChip(digits: String) {
        val out = strip(digits)
        assertFalse(
            "$digits 的候选条不应出现纯数字串 chip，实际：$out",
            out.any { text -> text.isNotEmpty() && text.all { it.isDigit() } },
        )
    }

    private fun charCount(text: String): Int = text.codePointCount(0, text.length)

    // ---- 1. 在干什么 ----------------------------------------------------

    @Test
    fun realTablesOfferZaiGanShenMeFirst() = assertFirst("924426743663", "在干什么")

    @Test
    fun realTablesOfferZaiGanShenMe() {
        // 同码桶的第一个词现在是「在搞什么」；规格要求整句「在干什么」也能出现。
        assertAnywhere("924426743663", "在干什么")
        assertNoNumericChip("924426743663")
    }

    // ---- 2. 高行健 ------------------------------------------------------

    @Test
    fun realTablesOfferGaoXingJian() {
        assertAnywhere("42694645426", "高行健")
        assertAnywhere("426946645426", "高行健")
    }

    // ---- 3. 萌萌哒 ------------------------------------------------------

    @Test
    fun realTablesOfferMengMengDa() {
        assertTopContains("6364636432", "萌萌哒")
        assertNoNumericChip("6364636432")
        val head = strip("6364636432").take(8)
        assertTrue(
            "前 8 个候选不应有超过 4 个汉字的词，实际：$head",
            head.all { charCount(it) <= 4 },
        )
    }

    // ---- 4. 也是服了 ----------------------------------------------------

    @Test
    fun realTablesOfferYeShiFuLe() {
        val out = strip("937443853")
        assertTrue(
            "937443853 的首候选不应是超过 4 个汉字的词，实际：${out.take(3)}",
            out.isNotEmpty() && charCount(out.first()) <= 4,
        )
        assertTrue(
            "937443853 的前三个候选应含「也是服了」，实际：${out.take(3)}",
            out.take(3).contains("也是服了"),
        )
    }

    // ---- 5. 无语 / 喜欢 -------------------------------------------------

    @Test
    fun realTablesOfferWuYuHigh() = assertTopContains("9898", "无语")

    @Test
    fun realTablesOfferXiHuanHigh() = assertTopContains("944826", "喜欢")

    // ---- 7. emoji 与英文 ------------------------------------------------

    @Test
    fun emojiPhraseXsAppearsInNineKey() {
        val out = NineKeyCandidateRules.candidatesFor(
            "97",
            phrases,
            indexTable,
            englishTable,
            limit = 32,
        )
        assertTrue("九键 97 的候选应含 🤣，实际：$out", out.contains("🤣"))
    }

    @Test
    fun englishWordsWorkInNineKey() {
        val hello = NineKeyCandidateRules.candidatesFor(
            "43556",
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            englishTable,
            limit = 32,
        )
        assertTrue("43556 应出 hello，实际：$hello", hello.any { it.equals("hello", true) })

        val gemini = NineKeyCandidateRules.candidatesFor(
            "436464",
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            englishTable,
            limit = 32,
        )
        assertTrue("436464 应出 gemini，实际：$gemini", gemini.any { it.equals("gemini", true) })
    }

    // ---- 8. 纯数字 chip -------------------------------------------------

    @Test
    fun noNumericSyllableChips() {
        listOf(
            "924426743663",
            "42694645426",
            "426946645426",
            "6364636432",
            "937443853",
            "9898",
            "944826",
            "97",
        ).forEach { assertNoNumericChip(it) }
    }

    // ---- helpers --------------------------------------------------------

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
}
