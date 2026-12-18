/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression checks for the words the nine-key tables must ship:
 * `haoba -> 好吧`, `38 (du/fu) -> 毒`, and the initials bucket of `38`.
 */
class NineKeyAssetInjectionTest {

    private fun asset(path: String): File {
        val candidates = listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
        return candidates.firstOrNull { it.exists() }
            ?: error("missing test asset: $path")
    }

    private fun lines(path: String): List<String> = asset(path).readLines()

    @Test
    fun haobaHasAnExactFullPinyinEntry() {
        val entry = lines("usr/share/fcitx5/pinyin/t9-full.txt")
            .firstOrNull { it.startsWith("42622=") }
        assertTrue("42622=... missing", entry != null)
        assertTrue(entry!!.contains("好吧"))
        assertTrue(entry.contains("hao'ba"))
    }

    @Test
    fun duCharactersLeadTheThirtyEightBucket() {
        val chars = lines("ninekey/t9-chars.tsv")
            .filter { it.startsWith("38\t") }
            .map { it.substringAfter('\t') }
        assertEquals(listOf("毒", "读", "度", "独", "督"), chars.take(5))
    }

    @Test
    fun indexBucketThirtyEightContainsDuWords() {
        val bucket = lines("usr/share/fcitx5/pinyin/t9-index.txt")
            .firstOrNull { it.startsWith("38=") }
            ?.substringAfter('=')
            ?.split('|')
            ?: error("38 bucket missing")
        assertTrue("毒 not in $bucket", bucket.contains("毒"))
        assertTrue(bucket.size <= 32)
    }

    private fun bucket(digits: String): List<String> =
        lines("usr/share/fcitx5/pinyin/t9-index.txt")
            .firstOrNull { it.startsWith("$digits=") }
            ?.substringAfter('=')
            ?.split('|')
            ?: error("$digits bucket missing")

    @Test
    fun ahaHasAWordThatReadsAhaFirst() {
        val full = lines("usr/share/fcitx5/pinyin/t9-full.txt")
            .firstOrNull { it.startsWith("242=") }
            ?: error("242 full entry missing")
        assertTrue("啊哈 should lead 242: $full", full.startsWith("242=啊哈|a'ha"))
        assertEquals("啊哈", bucket("242").first())
    }

    @Test
    fun hexieSuppliesTheExpectedWords() {
        val full = lines("usr/share/fcitx5/pinyin/t9-full.txt")
            .firstOrNull { it.startsWith("43943=") }
            ?: error("43943 full entry missing")
        listOf("和谐", "河蟹", "喝些", "喝血").forEach {
            assertTrue("$it missing from $full", full.contains(it))
        }
        assertEquals(listOf("和谐", "河蟹"), bucket("43").take(2))
    }

    @Test
    fun buyaoLeadsItsBuckets() {
        val full = lines("usr/share/fcitx5/pinyin/t9-full.txt")
            .firstOrNull { it.startsWith("28926=") }
            ?: error("28926 full entry missing")
        assertTrue(full.startsWith("28926=不要|bu'yao"))
        assertEquals("不要", bucket("28").first())
    }

    @Test
    fun kuLeadsTheFiftyEightTables() {
        assertEquals("哭", bucket("58").first())
        val chars = lines("ninekey/t9-chars.tsv")
            .filter { it.startsWith("58\t") }
            .map { it.substringAfter('\t') }
        assertEquals("哭", chars.first())
    }

    @Test
    fun longInitialsRunHasAnAbbreviation() {
        val abbrev = lines("ninekey/t9-abbrev.tsv")
            .firstOrNull { it.startsWith("49559397\t") }
            ?: error("abbreviation missing")
        assertTrue(abbrev.contains("关于莉莉周的一切"))
        assertTrue(bucket("49559397").contains("关于莉莉周的一切"))
    }
}
