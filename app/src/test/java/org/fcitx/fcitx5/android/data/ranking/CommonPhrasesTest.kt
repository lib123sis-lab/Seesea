/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException

/**
 * The colloquial phrase table behind `行吧` and friends: parsing, normalisation, the per-pinyin cap
 * and the shipping asset itself.
 *
 * The shipping-asset case walks up from the test working directory to `app/src/main/assets`, the
 * same way `NineKeyDpSegmenterTest` finds its tables, so the file that ships is the file that is
 * asserted — a typo in the TSV fails the build instead of quietly disappearing at runtime.
 */
class CommonPhrasesTest {

    @Before
    fun setUp() {
        CommonPhrases.clear()
    }

    @After
    fun tearDown() {
        CommonPhrases.clear()
    }

    private fun load(text: String) {
        CommonPhrases.load { ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)) }
    }

    private fun assetDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        throw IllegalStateException("app/src/main/assets not found")
    }

    @Test
    fun lookupBeforeLoadIsEmpty() {
        assertFalse(CommonPhrases.isLoaded())
        assertEquals(emptyList<String>(), CommonPhrases.lookup("xingba"))
        assertFalse(CommonPhrases.contains("行吧"))
    }

    @Test
    fun loadsPinyinToWords() {
        load("xingba\t行吧\nhaoba\t好吧\n")
        assertTrue(CommonPhrases.isLoaded())
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xingba"))
        assertEquals(listOf("好吧"), CommonPhrases.lookup("haoba"))
        assertEquals(2, CommonPhrases.pinyinCount)
        assertEquals(2, CommonPhrases.wordCount)
    }

    @Test
    fun lookupNormalisesCaseSeparatorsAndTones() {
        load("xingba\t行吧\n")
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xing'ba"))
        assertEquals(listOf("行吧"), CommonPhrases.lookup("XING BA"))
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xíng bā"))
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xing|ba"))
        assertEquals(listOf("行吧"), CommonPhrases.lookup("  XingBa  "))
        assertEquals("xingba", CommonPhrases.normalize("XÍNG'BĀ"))
        assertEquals(emptyList<String>(), CommonPhrases.lookup(""))
    }

    @Test
    fun capsWordsPerPinyinInFileOrder() {
        load("haoba\t好吧\nhaoba\t好爸\nhaoba\t好八\nhaoba\t号吧\nhaoba\t浩巴\n")
        assertEquals(listOf("好吧", "好爸", "好八", "号吧"), CommonPhrases.lookup("haoba"))
        // The cap is a display limit, not a parser limit: every word is still known to contains().
        assertEquals(5, CommonPhrases.wordCount)
        assertTrue(CommonPhrases.contains("浩巴"))
    }

    @Test
    fun duplicateLinesAreDeduplicated() {
        load("xingba\t行吧\nxingba\t行吧\nxingba\t行吧\n")
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xingba"))
        assertEquals(1, CommonPhrases.wordCount)
    }

    @Test
    fun malformedLinesAreSkipped() {
        load("# 注释\n\n行吧\nxingba\t\n\t行吧\n")
        assertTrue(CommonPhrases.lookup("xingba").isEmpty())
        assertEquals(0, CommonPhrases.wordCount)
        // A third column is tolerated, but only the second one is the word.
        load("xingba\t行吧\textra\n")
    }

    @Test
    fun thirdColumnIsIgnoredButFirstTwoAreKept() {
        load("xingba\t行吧\textra\n")
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xingba"))
        assertTrue(CommonPhrases.contains("行吧"))
        assertFalse(CommonPhrases.contains("行吧\textra"))
    }

    @Test
    fun emptyContentLeavesAnEmptyTable() {
        load("")
        assertTrue(CommonPhrases.isLoaded())
        assertEquals(0, CommonPhrases.pinyinCount)
        assertEquals(0, CommonPhrases.wordCount)
        assertEquals(emptyList<String>(), CommonPhrases.lookup("xingba"))
    }

    @Test
    fun missingAssetLeavesAnEmptyTable() {
        CommonPhrases.load { throw FileNotFoundException("ranking/common-phrases.tsv") }
        assertTrue(CommonPhrases.isLoaded())
        assertEquals(0, CommonPhrases.wordCount)
        assertEquals(emptyList<String>(), CommonPhrases.lookup("xingba"))
    }

    @Test
    fun loadIsIdempotentUntilCleared() {
        load("xingba\t行吧\n")
        load("haoba\t好吧\n")
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xingba"))
        assertTrue(CommonPhrases.lookup("haoba").isEmpty())
    }

    @Test
    fun clearAllowsReloadingNewContent() {
        load("xingba\t行吧\n")
        CommonPhrases.clear()
        assertFalse(CommonPhrases.isLoaded())
        assertEquals(emptyList<String>(), CommonPhrases.lookup("xingba"))
        load("haoba\t好吧\n")
        assertEquals(listOf("好吧"), CommonPhrases.lookup("haoba"))
        assertTrue(CommonPhrases.lookup("xingba").isEmpty())
    }

    @Test
    fun polyphonicWordUsesTheTypedReading() {
        // 银行 is `yinhang`, never `yinxing`; the table has to carry the common reading.
        load("yinhang\t银行\n")
        assertEquals(listOf("银行"), CommonPhrases.lookup("yinhang"))
        assertTrue(CommonPhrases.lookup("yinxing").isEmpty())
    }

    @Test
    fun shippingTableCoversTheEverydayPhrases() {
        val assets = assetDir()
        CommonPhrases.load { name -> File(assets, name).inputStream() }

        assertTrue(CommonPhrases.isLoaded())
        assertTrue("expected at least 300 entries", CommonPhrases.wordCount >= 300)
        assertTrue(CommonPhrases.pinyinCount >= 300)

        assertEquals(listOf("行吧"), CommonPhrases.lookup("xingba"))
        assertEquals(listOf("好的"), CommonPhrases.lookup("haode"))
        assertEquals(listOf("可以"), CommonPhrases.lookup("keyi"))
        assertEquals(listOf("没问题"), CommonPhrases.lookup("meiwenti"))
        assertEquals(listOf("不好意思"), CommonPhrases.lookup("buhaoyisi"))
        assertEquals(listOf("睡觉"), CommonPhrases.lookup("shuijiao"))
        assertEquals("越孤独", CommonPhrases.lookup("yuegudu").first())
        assertEquals("你毕业", CommonPhrases.lookup("nibiye").first())
        assertEquals(listOf("那你", "纳尼"), CommonPhrases.lookup("nani"))
        assertTrue(CommonPhrases.contains("行不行"))
        assertTrue(CommonPhrases.contains("下班了"))
        assertTrue(CommonPhrases.contains("点外卖"))
        assertTrue(CommonPhrases.contains("截止日期"))
        assertTrue(CommonPhrases.lookup("zzzzzz").isEmpty())

        // The asset itself: UTF-8, no BOM, tab separated, no header line.
        val lines = File(assets, CommonPhrases.ASSET).readLines(Charsets.UTF_8)
        assertTrue(lines.size >= 300)
        assertTrue(lines.none { it.startsWith("#") })
        assertTrue(lines.all { it.count { char -> char == '\t' } == 1 })
        // 表按 letters 排序，首行不固定是 xingba；只要求是「字母 + 制表符 + 汉字」的数据行（无表头/无 BOM）。
        assertTrue(lines.first().matches(Regex("[a-z]+\\t[^\\t]+")))
    }
}
