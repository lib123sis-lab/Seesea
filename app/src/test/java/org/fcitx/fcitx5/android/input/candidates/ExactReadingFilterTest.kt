/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class ExactReadingFilterTest {

    private val readings = mapOf(
        "和" to "he",
        "河" to "he",
        "喝" to "he",
        "盒马" to "hema",
        "和鸣" to "heming",
        "你好" to "nihao",
        "你" to "ni",
    )

    private fun pinyinOf(text: String): String? = readings[text]

    @Test
    fun singleSyllableDropsLongerPrefixExpansions() {
        val texts = listOf("盒马", "和鸣", "和", "河", "喝")
        val out = ExactReadingFilter.apply(texts, "he", ::pinyinOf)
        assertEquals(listOf("和", "河", "喝"), out)
    }

    @Test
    fun multiSyllableKeepsExactWordsOnly() {
        val texts = listOf("你好", "盒马", "和")
        val out = ExactReadingFilter.apply(texts, "nihao", ::pinyinOf)
        assertEquals(listOf("你好"), out)
    }

    @Test
    fun halfSyllableFallsBackToOriginalOrder() {
        val texts = listOf("盒马", "和鸣")
        val out = ExactReadingFilter.apply(texts, "hem", ::pinyinOf)
        assertEquals(texts, out)
    }

    @Test
    fun unknownReadingsNeverCrashAndNeverEmptyTheStrip() {
        val texts = listOf("??", "盒马")
        val out = ExactReadingFilter.apply(texts, "he", ::pinyinOf)
        assertEquals(texts, out)
    }
}
