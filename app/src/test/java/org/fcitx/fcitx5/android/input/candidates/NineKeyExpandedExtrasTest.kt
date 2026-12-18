package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 九键展开窗的追加逻辑。
 *
 * 核心回归：3 位及以上数字串过去在展开窗里拿不到任何追加词（只有候选条那一屏），
 * 而键盘其实已经把深前缀词算好放进 `expandedTexts()`。
 */
class NineKeyExpandedExtrasTest {

    @Test
    fun exactSingleSyllableExtrasStayAfterStripBeforeDeepWordsAndRespectHidden() {
        val strip = listOf("富", "夫")
        val exact = listOf("夫", "服", "福", "副")
        val deep = listOf("深词", "服")
        val extras = NineKeyExpandedExtras.merge(strip, "38", exact + deep,
            isHidden = { it == "副" })
        assertEquals(listOf("服", "福", "深词"), extras)
        assertEquals(listOf("富", "夫", "服", "福", "深词"), strip + extras)
    }

    @Test
    fun emptyInputsProduceEmptyExtras() {
        assertEquals(emptyList<String>(), NineKeyExpandedExtras.merge(emptyList(), "24", emptyList()))
    }

    @Test
    fun expandedWordsComeFirstAndBucketsFollowWithoutDuplicates() {
        val extras = NineKeyExpandedExtras.merge(
            existing = listOf("和", "很"),
            code = "24",
            expanded = listOf("很好", "和", "很慢"),
            bucket = listOf("很慢", "回家"),
        )
        assertEquals(listOf("很好", "很慢", "回家"), extras)
    }

    @Test
    fun threeDigitRunsNowGetExtraWords() {
        // 真实故障现场：候选条只有三个词，3 位数字串的展开窗过去是空的。
        val strip = listOf("今天", "金田", "紧贴")
        val deep = listOf("今天天气", "今天上午", "金田一")
        val extras = NineKeyExpandedExtras.merge(
            existing = strip,
            code = "536",
            expanded = deep,
            bucket = emptyList(),
        )
        assertEquals(deep, extras)
        assertTrue("3 位串必须能追加候选", extras.isNotEmpty())
    }

    @Test
    fun candidateEqualToTheDigitsIsNoiseAndIsDropped() {
        val extras = NineKeyExpandedExtras.merge(
            existing = emptyList(),
            code = "536",
            expanded = listOf("536", "今天"),
        )
        assertEquals(listOf("今天"), extras)
    }

    @Test
    fun blankWordsAreSkipped() {
        val extras = NineKeyExpandedExtras.merge(
            existing = emptyList(),
            code = "2",
            expanded = listOf("", "  ", "啊"),
        )
        assertEquals(listOf("啊"), extras)
    }

    @Test
    fun extrasAreCapped() {
        val many = (1..(NineKeyExpandedExtras.MAX_EXTRA + 50)).map { "词$it" }
        val extras = NineKeyExpandedExtras.merge(emptyList(), "2", many)
        assertEquals(NineKeyExpandedExtras.MAX_EXTRA, extras.size)
        assertEquals("词1", extras.first())
    }
}
