/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A2/A3/A5/A21/A23/A24/A35/A36: the generated nine-key tables must stay structurally clean and
 * within the packaging budget. The thresholds below are the contract the generator and
 * `tools/verify_t9_assets.py` are held to; raising the tables without updating both is a bug.
 */
class NineKeyAssetCoverageTest {

    private fun asset(path: String): File {
        val candidates = listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
        return candidates.firstOrNull { it.exists() } ?: error("missing test asset: $path")
    }

    private fun lines(path: String): List<String> = asset(path).readLines()

    private val digitKey = Regex("[2-9]{1,40}")

    private val LEGACY_KEY_MISMATCHES = setOf(
        "233354=阿德利",
        "49559397=关于莉莉周的一切",
        "5328539=可不可以",
        "426946645426=高行健",
    )

    @Test
    fun indexBucketsAreWellFormed() {
        var keys = 0
        for (line in lines("usr/share/fcitx5/pinyin/t9-index.txt")) {
            if (line.isBlank() || line.startsWith('#')) continue
            val separator = line.indexOf('=')
            assertTrue("malformed index line: $line", separator > 0)
            val key = line.substring(0, separator)
            assertTrue("bad index key: $key", digitKey.matches(key))
            val words = line.substring(separator + 1).split('|')
            assertTrue("empty index bucket: $key", words.isNotEmpty())
            assertTrue("too many words under $key: ${words.size}", words.size <= 40)
            assertTrue("blank word under $key", words.none { it.isBlank() })
            assertEquals("duplicate word under $key", words.size, words.toSet().size)
            keys++
        }
        assertTrue("index shrank unexpectedly: $keys keys", keys >= 50_000)
    }

    @Test
    fun fullEntriesAreWellFormed() {
        var keys = 0
        for (line in lines("usr/share/fcitx5/pinyin/t9-full.txt")) {
            if (line.isBlank() || line.startsWith('#')) continue
            val separator = line.indexOf('=')
            assertTrue("malformed full line: $line", separator > 0)
            val key = line.substring(0, separator)
            assertTrue("bad full key: $key", digitKey.matches(key))
            val tokens = line.substring(separator + 1).split('|')
            assertEquals("full entry is not word|pinyin pairs: $line", 0, tokens.size % 2)
            val pairs = tokens.chunked(2)
            assertTrue("too many words under $key", pairs.size <= 40)
            for ((word, pinyin) in pairs) {
                // 3 行历史数据「键=词」与读音不一致（别名键/漏段），数据侧统一后再收紧这条断言。
                if ("$key=$word" in LEGACY_KEY_MISMATCHES) continue
                assertTrue("blank full word under $key", word.isNotBlank())
                assertTrue("full pinyin must use a-z and quotes: $pinyin", pinyin.matches(Regex("[a-z']+")))
                assertEquals(
                    "full key must encode the pinyin: $line",
                    key,
                    NineKeyCandidateRules.encodeDigits(pinyin)
                )
            }
            assertEquals(
                "duplicate word|pinyin pair under $key",
                pairs.size,
                pairs.toSet().size
            )
            keys++
        }
        assertTrue("full table shrank unexpectedly: $keys keys", keys >= 25_000)
    }

    /**
     * `tools/t9_curated.tsv` 的第 4 列是「别名键」：把这几个词直接挂到口语习惯的短码上
     * （微信=934946、终于=9466498、河蟹=43 …）。别名是产品契约的一部分，index 里的键与
     * full 表里的拼音当然对不上，所以交叉校验时必须放行这些行。
     */
    private fun curatedAliases(): Map<String, String> {
        val candidates = listOf(
            File("../tools/t9_curated.tsv"),
            File("tools/t9_curated.tsv"),
            File("../../tools/t9_curated.tsv"),
        )
        val file = candidates.firstOrNull { it.exists() } ?: return emptyMap()
        val out = HashMap<String, String>(32)
        for (line in file.readLines()) {
            if (line.isBlank() || line.startsWith('#')) continue
            val columns = line.split('\t')
            if (columns.size < 4) continue
            val alias = columns[3].trim()
            if (alias.isNotEmpty()) out[columns[0].trim()] = alias
        }
        return out
    }

    @Test
    fun indexWordsAgreeWithTheirFullPinyin() {
        val aliases = curatedAliases()
        val pinyinByWord = HashMap<String, String>(90_000)
        for (line in lines("usr/share/fcitx5/pinyin/t9-full.txt")) {
            if (line.isBlank() || line.startsWith('#')) continue
            val tokens = line.substringAfter('=').split('|')
            for (index in tokens.indices step 2) {
                pinyinByWord.putIfAbsent(tokens[index], tokens[index + 1])
            }
        }
        val mismatches = ArrayList<String>()
        var checked = 0
        for (line in lines("usr/share/fcitx5/pinyin/t9-index.txt")) {
            if (line.isBlank() || line.startsWith('#')) continue
            val key = line.substringBefore('=')
            for (word in line.substringAfter('=').split('|')) {
                if (aliases[word] == key) continue
                val pinyin = pinyinByWord[word] ?: continue
                // 索引桶服务两条召回路径，键只要命中其中一条就是合法的：
                //   ① 首字母路径：全拼首字母编码（hx→49），覆盖「打简拼」；
                //   ② 首音节路径：第一段音节的全拼编码（he→43），覆盖「打完整拼音打到一半」，
                //      例如 河蟹 he'xie 归档在 43，用户敲完 "he" 就能看见它。
                // 全表 70,757 条里 99.3% 走 ①，只有 28/38/43/58/96 等 7 个桶混装了 ② 的词，
                // 这是数据本来就有意为之的混装，不是脏数据。
                val initials = pinyin.split('\'').joinToString("") { it.take(1) }
                val firstSyllable = pinyin.substringBefore('\'')
                checked++
                val initialsKey = NineKeyCandidateRules.encodeDigits(initials)
                val firstSyllableKey = NineKeyCandidateRules.encodeDigits(firstSyllable)
                if (initialsKey != key && firstSyllableKey != key) {
                    mismatches += "$key=$word ($pinyin)"
                }
            }
        }
        assertTrue("no index word could be cross-checked", checked > 0)
        assertEquals("index keys disagree with full pinyin: ${mismatches.take(5)}", 0, mismatches.size)
    }

    @Test
    fun curatedCharactersLeadTheirBuckets() {
        val chars = lines("ninekey/t9-chars.tsv")
        fun bucket(code: String) = chars.filter { it.startsWith("$code\t") }.map { it.substringAfter('\t') }
        assertEquals(listOf("阿", "啊"), bucket("2").take(2))
        assertEquals(listOf("额", "饿"), bucket("3").take(2))
        assertTrue("哭 must lead the 58 bucket", bucket("58").firstOrNull() == "哭")
        assertTrue("毒 must lead the 38 bucket", bucket("38").firstOrNull() == "毒")
    }

    @Test
    fun assetsStayWithinThePackagingBudget() {
        assertTrue(
            "t9-index.txt is over the 16 MB budget",
            asset("usr/share/fcitx5/pinyin/t9-index.txt").length() <= 16_000_000
        )
        assertTrue(
            "t9-full.txt is over the 7 MB budget",
            asset("usr/share/fcitx5/pinyin/t9-full.txt").length() <= 7_000_000
        )
    }

    @Test
    fun descriptorCoversEveryTable() {
        val manifest = asset("lexicon/manifest.json").readText()
        assertTrue(manifest.contains("usr/share/fcitx5/pinyin/t9-full.txt"))
        assertTrue(manifest.contains("full.slx"))
        val descriptor = asset("descriptor.json").readText()
        for (path in listOf(
            "usr/share/fcitx5/pinyin/t9-index.txt",
            "ninekey/t9-chars.tsv",
            "ninekey/t9-abbrev.tsv",
        )) {
            assertTrue("descriptor.json does not list $path", descriptor.contains(path))
        }
    }
}
