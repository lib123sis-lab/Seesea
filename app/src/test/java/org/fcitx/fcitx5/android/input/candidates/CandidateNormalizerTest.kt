/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.pinyin.CandidateNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateNormalizerTest {

    @Test
    fun fullwidthAsciiNormalizesToHalfwidth() {
        // 引擎的全角输出（ＡＢＣ / １２３）与半角写法是同一个候选。
        assertEquals("abc123", CandidateNormalizer.key("ＡＢＣ１２３"))
        // 保留第一次出现的写法（全角），后面的半角重复项被丢掉。
        assertEquals(
            listOf("ＡＢＣ", "def"),
            CandidateNormalizer.dedupeByKey(listOf("ＡＢＣ", "ABC", "def"))
        )
    }

    @Test
    fun caseIsIgnoredButFirstWritingSurvives() {
        assertEquals(CandidateNormalizer.key("Hello"), CandidateNormalizer.key("hELLo"))
        // 去重保留第一次出现的文本，不会改写成小写。
        assertEquals(
            listOf("Hello", "world"),
            CandidateNormalizer.dedupeByKey(listOf("Hello", "hELLo", "world"))
        )
    }

    @Test
    fun commonTraditionalVariantsCollapseToSimplified() {
        assertEquals("后台", CandidateNormalizer.key("後臺"))
        assertEquals("里面", CandidateNormalizer.key("裡面"))
        assertEquals("还", CandidateNormalizer.key("還"))
        assertEquals(
            listOf("後臺", "時間"),
            CandidateNormalizer.dedupeByKey(listOf("後臺", "后台", "時間", "时间"))
        )
    }

    @Test
    fun zeroWidthCharactersDoNotSplitDuplicates() {
        // 从网页/聊天记录粘贴时常见的零宽字符：ZWSP、ZWNJ、ZWJ、BOM、软连字符。
        val variants = listOf(
            "你\u200B好",
            "你\u200C好",
            "你\u200D好",
            "\uFEFF你好",
            "你\u00AD好",
        )
        variants.forEach { assertEquals("你好", CandidateNormalizer.key(it)) }
        // 保留第一份写法；后面 4 个只差不可见字符的副本全部丢弃。
        assertEquals(listOf(variants.first()), CandidateNormalizer.dedupeByKey(variants))
    }

    @Test
    fun leadingAndTrailingWhitespaceIsTrimmed() {
        assertEquals("杭州", CandidateNormalizer.key("  杭州 \u3000"))
        assertEquals("hangzhou", CandidateNormalizer.key("\u00A0hangzhou\u3000"))
        assertEquals("杭州", CandidateNormalizer.key("\n杭州\t"))
    }

    @Test
    fun dedupePreservesOrderAndKeepsOnlyFirstOccurrence() {
        assertEquals(
            listOf("杭州", "含", "杭州话"),
            CandidateNormalizer.dedupeByKey(listOf("杭州", "含", "杭州", "杭州话", "含"))
        )
    }

    @Test
    fun emptyAndInvisibleOnlyInputHasEmptyKey() {
        assertEquals("", CandidateNormalizer.key(""))
        assertEquals("", CandidateNormalizer.key("   "))
        assertEquals("", CandidateNormalizer.key("\u200B\uFEFF"))
        assertEquals(emptyList<String>(), CandidateNormalizer.dedupeByKey(emptyList()))
        assertTrue(CandidateNormalizer.dedupeByKey(listOf("河")).size == 1)
    }

    @Test
    fun dedupeIsStableWhenNothingRepeats() {
        val items = listOf("q", "w", "e", "r")
        assertEquals(items, CandidateNormalizer.dedupeByKey(items))
    }
}
