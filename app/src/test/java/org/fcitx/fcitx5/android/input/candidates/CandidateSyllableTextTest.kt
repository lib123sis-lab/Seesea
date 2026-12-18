/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CandidateSyllableTextTest {

    @Test
    fun multiSyllablePreeditGetsSeparators() {
        assertEquals("ni|hao", CandidateSyllableText.separated("ni hao"))
        assertEquals("ni|hao", CandidateSyllableText.separated("ni|hao"))
        assertEquals("ni|hao", CandidateSyllableText.separated("ni'hao"))
        assertEquals("ni|hao", CandidateSyllableText.separated("ni\u00b7hao"))
        // Item 33: the separator is a display choice, not a hardcoded character.
        assertEquals("ni-hao", CandidateSyllableText.separated("ni hao", "-"))
    }

    @Test
    fun singleSyllableAndNonPinyinKeepPlainPresentation() {
        assertNull(CandidateSyllableText.separated("ni"))
        assertNull(CandidateSyllableText.separated("hello"))
        assertNull(CandidateSyllableText.separated("ni hao3"))
        assertNull(CandidateSyllableText.separated(""))
        assertNull(CandidateSyllableText.separated(null))
        // A too long run is not a pinyin composition; leave it alone rather than guess.
        assertNull(CandidateSyllableText.separated("abcdefghij klm"))
    }

    @Test
    fun placeholderPrefersPreeditThenDigitsThenEllipsis() {
        assertEquals("ni|hao", CandidateSyllableText.placeholder("ni hao", "9527"))
        assertEquals("ni", CandidateSyllableText.placeholder("ni", "9527"))
        assertEquals("9527", CandidateSyllableText.placeholder(null, "9527"))
        // Item 36: a composition that is not formattable still gets a visible chip.
        assertEquals(CandidateSyllableText.ELLIPSIS, CandidateSyllableText.placeholder("", null))
        assertNull(CandidateSyllableText.placeholder(null, null))
    }

    @Test
    fun ellipsizeCountsCodePointsAndRespectsBudget() {
        assertEquals("可不可以", CandidateSyllableText.ellipsize("可不可以"))
        assertEquals("0123456789", CandidateSyllableText.ellipsize("0123456789"))
        assertEquals("012345678" + CandidateSyllableText.ELLIPSIS,
            CandidateSyllableText.ellipsize("0123456789A"))
        // A surrogate pair is one code point and must never be split.
        val astral = "\uD840\uDC00\uD840\uDC00\uD840\uDC00"
        assertEquals(astral, CandidateSyllableText.ellipsize(astral, maxCodePoints = 3))
        val shortened = CandidateSyllableText.ellipsize(astral, maxCodePoints = 2)
        assertEquals(2, Character.codePointCount(shortened, 0, shortened.length))
        assertEquals(CandidateSyllableText.ELLIPSIS, shortened.takeLast(1))
    }

    @Test
    fun pageCountUsesExpandedPagerSize() {
        assertEquals(1, CandidateSyllableText.pageCount(0))
        assertEquals(1, CandidateSyllableText.pageCount(1))
        assertEquals(1, CandidateSyllableText.pageCount(CandidateSyllableText.PAGE_SIZE))
        assertEquals(2, CandidateSyllableText.pageCount(CandidateSyllableText.PAGE_SIZE + 1))
        assertEquals(3, CandidateSyllableText.pageCount(CandidateSyllableText.PAGE_SIZE * 3))
        assertEquals(2, CandidateSyllableText.pageCount(5, pageSize = 4))
        assertEquals(1, CandidateSyllableText.pageCount(5, pageSize = 0))
    }

    @Test
    fun pageLabelIsAlwaysReportedForConsistency() {
        assertEquals("1/1", CandidateSyllableText.pageLabel(1, 1))
        assertNull(CandidateSyllableText.pageLabel(1, 0))
        assertEquals("1/3", CandidateSyllableText.pageLabel(1, 3))
        assertEquals("3/3", CandidateSyllableText.pageLabel(5, 3))
        assertEquals("1/2", CandidateSyllableText.pageLabel(0, 2))
    }
}
