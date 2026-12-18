/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.preedit.LatinPreeditNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LatinPreeditNormalizerTest {

    @Test
    fun mergesAsciiLetterRuns() {
        assertEquals("dt", LatinPreeditNormalizer.merge("d t"))
        assertEquals("amap", LatinPreeditNormalizer.merge("a ma p"))
        assertEquals("hello", LatinPreeditNormalizer.merge("he llo"))
    }

    @Test
    fun mergesFullSyllableSpacing() {
        assertEquals("nihao", LatinPreeditNormalizer.merge("ni hao"))
        assertEquals("zhongguo", LatinPreeditNormalizer.merge("zhong guo"))
        assertEquals("iamamap", LatinPreeditNormalizer.merge("i am a map"))
    }

    @Test
    fun mergesRepeatedAndSingleLetterSpacing() {
        assertEquals("hhh", LatinPreeditNormalizer.merge("h h h"))
        assertEquals("hhh ", LatinPreeditNormalizer.merge("h h h "))
        assertEquals(" hh", LatinPreeditNormalizer.merge(" h h"))
        assertEquals("nihao", LatinPreeditNormalizer.merge("ni  hao"))
        assertEquals("dt ", LatinPreeditNormalizer.merge("d t "))
    }

    @Test
    fun ignoresTextWithoutSpacesOrWithSymbols() {
        assertEquals("hello", LatinPreeditNormalizer.merge("hello"))
        assertEquals("d-t", LatinPreeditNormalizer.merge("d-t"))
        assertEquals("ni hao!", LatinPreeditNormalizer.merge("ni hao!"))
        assertEquals("你好", LatinPreeditNormalizer.merge("你好"))
        assertEquals("", LatinPreeditNormalizer.merge(""))
    }

    @Test
    fun keepsCursorOnMergedText() {
        assertEquals("dt" to 2, LatinPreeditNormalizer.mergeWithCursor("d t", 3))
        assertEquals("amap" to 2, LatinPreeditNormalizer.mergeWithCursor("a ma p", 3))
        assertEquals("nihao" to 2, LatinPreeditNormalizer.mergeWithCursor("ni hao", 3))
        assertEquals("hhh" to 2, LatinPreeditNormalizer.mergeWithCursor("h h h", 3))
        assertEquals(" hh" to 3, LatinPreeditNormalizer.mergeWithCursor(" h h", 4))
        assertEquals("hhh " to 2, LatinPreeditNormalizer.mergeWithCursor("h h h ", 4))
    }

    @Test
    fun strictCompositionMergesOnlyShortSegments() {
        assertEquals("tb", LatinPreeditNormalizer.mergeComposition("t b"))
        assertEquals("dt", LatinPreeditNormalizer.mergeComposition("d t"))
        assertEquals("amap", LatinPreeditNormalizer.mergeComposition("a ma p"))
        assertEquals("hhh", LatinPreeditNormalizer.mergeComposition("h h h"))
        assertEquals("hhh ", LatinPreeditNormalizer.mergeComposition("h h h "))
        assertEquals(" hh", LatinPreeditNormalizer.mergeComposition(" h h"))
        assertEquals("tb", LatinPreeditNormalizer.mergeComposition("t  b"))
    }

    @Test
    fun strictCompositionLeavesLongSegmentsAndSymbolsUntouched() {
        assertEquals("nihao", LatinPreeditNormalizer.mergeComposition("ni hao"))
        assertEquals("hello", LatinPreeditNormalizer.mergeComposition("he llo"))
        assertEquals("NewYork", LatinPreeditNormalizer.mergeComposition("New York"))
        assertEquals("t b!", LatinPreeditNormalizer.mergeComposition("t b!"))
        assertEquals("t 1", LatinPreeditNormalizer.mergeComposition("t 1"))
        assertEquals("KFCE", LatinPreeditNormalizer.mergeComposition("KFC E"))
        assertEquals("tb", LatinPreeditNormalizer.mergeComposition("tb"))
        assertEquals("", LatinPreeditNormalizer.mergeComposition(""))
    }

    @Test
    fun strictCompositionKeepsCursorOnMergedText() {
        assertEquals("tb" to 1, LatinPreeditNormalizer.mergeCompositionWithCursor("t b", 2))
        assertEquals("hhh" to 2, LatinPreeditNormalizer.mergeCompositionWithCursor("h h h", 4))
        assertEquals("hhh " to 2, LatinPreeditNormalizer.mergeCompositionWithCursor("h h h ", 4))
        assertEquals("nihao" to 2, LatinPreeditNormalizer.mergeCompositionWithCursor("ni hao", 3))
        assertEquals("tb" to -1, LatinPreeditNormalizer.mergeCompositionWithCursor("t b", -1))
    }

    @Test
    fun commitPlanFinishesComposingWhenPayloadMatches() {
        val plan = LatinPreeditNormalizer.commitPlan(
            text = "t b",
            cursor = -1,
            hasComposition = true,
            composingText = "tb",
            nineKeyLocalPreedit = false
        )
        assertEquals("tb", plan.payload)
        assertTrue(plan.finishComposing)
    }

    @Test
    fun commitPlanReplacesComposingWhenPayloadDiffers() {
        val plan = LatinPreeditNormalizer.commitPlan(
            text = "t b",
            cursor = -1,
            hasComposition = true,
            composingText = "t b",
            nineKeyLocalPreedit = false
        )
        assertEquals("tb", plan.payload)
        assertFalse(plan.finishComposing)
    }

    @Test
    fun commitPlanSkipsNineKeyLocalPreedit() {
        val plan = LatinPreeditNormalizer.commitPlan(
            text = "t b",
            cursor = -1,
            hasComposition = true,
            composingText = "t b",
            nineKeyLocalPreedit = true
        )
        assertEquals("t b", plan.payload)
        assertFalse(plan.finishComposing)
    }
}
