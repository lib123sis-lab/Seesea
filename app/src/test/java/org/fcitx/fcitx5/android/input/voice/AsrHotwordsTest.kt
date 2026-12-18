/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrHotwordsTest {

    private val pronunciations = mapOf(
        '你' to "ni", '尼' to "ni", '泥' to "ni",
        '好' to "hao", '嚎' to "hao",
        '张' to "zhang", '三' to "san", '叁' to "can",
        '李' to "li", '四' to "si",
    )

    private fun table(vararg lines: String) =
        AsrHotwords.parse(lines.toList()) { pronunciations[it] }

    @Test
    fun malformedRowsAreSkipped() {
        val hotwords = table(
            "# comment",
            "你好\tn i\thao\t1.4",      // wrong column count? actually 4 columns
            "只有一个",
            "你好\tn i\thao",            // 4 columns again
            "错词\tn i\thao\t0",          // zero weight
            "正确词\tzheng que\t1.0",     // 3 columns but syllables do not match length (4 chars vs 2 syllables)
            "你好\tni hao\t1.4",
        )
        // Only the last row is structurally valid; it must still match.
        val hits = hotwords.hits("你好")
        assertEquals(1, hits.size)
        assertEquals("你好", hits[0].word)
        assertTrue(hits[0].exact)
    }

    @Test
    fun exactMatchReturnsFullBoost() {
        val hotwords = table("你好\tni hao\t1.4")
        val hits = hotwords.hits("今天你好")
        assertEquals(1, hits.size)
        assertTrue(hits[0].exact)
        assertEquals(1.4f, hits[0].boost, 0.0001f)
        assertEquals(1.4f, hotwords.boost("今天你好"), 0.0001f)
        assertEquals("今天你好", hotwords.rewrite("今天你好"))
    }

    @Test
    fun oneSyllableMissRewritesToHotword() {
        val hotwords = table("你好\tni hao\t1.4")
        val hits = hotwords.hits("尼好")
        assertEquals(1, hits.size)
        assertFalse(hits[0].exact)
        assertEquals(0.7f, hits[0].boost, 0.0001f)
        assertEquals("你好", hotwords.rewrite("尼好"))
    }

    @Test
    fun twoSyllableMissIsNotAHit() {
        val hotwords = table("你好\tni hao\t1.4")
        assertEquals(0, hotwords.hits("泥嚎").size)
    }

    @Test
    fun blacklistedWordIsNeverRewrittenAndSubtractsBoost() {
        val hotwords = table("尼好\tni hao\t-1.0")
        val hits = hotwords.hits("尼好")
        assertEquals(1, hits.size)
        assertTrue(hits[0].blacklisted)
        assertEquals(-1f, hits[0].boost, 0.0001f)
        assertEquals("尼好", hotwords.rewrite("尼好"))
        assertTrue(hotwords.boost("尼好") < 0f)
    }

    @Test
    fun rewriteUsesTheStrongestOverlappingHit() {
        val hotwords = table(
            "你好\tni hao\t1.4",
            "泥嚎\tni hao\t0.4",
        )
        assertEquals("你好", hotwords.rewrite("尼好"))
    }

    @Test
    fun boostAccumulatesAcrossNonOverlappingWords() {
        val hotwords = table(
            "张三\tzhang san\t1.2",
            "李四\tli si\t1.2",
        )
        assertEquals(2.4f, hotwords.boost("张三和李四"), 0.0001f)
    }

    @Test
    fun emptyOrUnreadableTextHasNoHits() {
        val hotwords = table("你好\tni hao\t1.4")
        assertTrue(hotwords.hits("").isEmpty())
        assertTrue(hotwords.hits("abc").isEmpty())
        assertEquals(0f, hotwords.boost("abc"), 0.0001f)
    }
}
