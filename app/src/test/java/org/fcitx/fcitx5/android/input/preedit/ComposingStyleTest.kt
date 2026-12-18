/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G28：组合文本样式策略。这层不碰 Android，所以规则可以被锁死。
 */
class ComposingStyleTest {

    @Test
    fun defaultIsFullSoNothingChangesForExistingUsers() {
        assertEquals(ComposingStyle.Mode.FULL, ComposingStyle.mode(hostStyle = false))
    }

    @Test
    fun turningOnHostStyleSwitchesMode() {
        assertEquals(ComposingStyle.Mode.HOST, ComposingStyle.mode(hostStyle = true))
    }

    @Test
    fun fullModePlansUnderlineAndBackgroundOverTheWholeText() {
        val plans = ComposingStyle.spanPlan(ComposingStyle.Mode.FULL, 7, 0x66008577.toInt())
        assertEquals(2, plans.size)
        assertEquals(ComposingStyle.SpanPlan.Kind.UNDERLINE, plans[0].kind)
        assertEquals(ComposingStyle.SpanPlan.Kind.BACKGROUND, plans[1].kind)
        plans.forEach {
            assertEquals(0, it.start)
            assertEquals(7, it.end)
        }
    }

    @Test
    fun backgroundCarriesTheHighlightColorButUnderlineDoesNotNeedIt() {
        val color = 0x66ABCDEF.toInt()
        val plans = ComposingStyle.spanPlan(ComposingStyle.Mode.FULL, 3, color)
        val background = plans.single { it.kind == ComposingStyle.SpanPlan.Kind.BACKGROUND }
        assertEquals(color, background.color)
    }

    @Test
    fun hostModePlansNoSpansAtAll() {
        assertTrue(ComposingStyle.spanPlan(ComposingStyle.Mode.HOST, 12, 0xFF000000.toInt()).isEmpty())
    }

    @Test
    fun emptyCompositionNeverPlansSpans() {
        assertTrue(ComposingStyle.spanPlan(ComposingStyle.Mode.FULL, 0, 0xFF000000.toInt()).isEmpty())
        assertTrue(ComposingStyle.spanPlan(ComposingStyle.Mode.FULL, -1, 0xFF000000.toInt()).isEmpty())
    }

    @Test
    fun planSpansCoverTheEntireCompositionSoPartialsCannotLeak() {
        val plans = ComposingStyle.spanPlan(ComposingStyle.Mode.FULL, 16, 0xFF112233.toInt())
        assertTrue(plans.all { it.start == 0 && it.end == 16 })
    }
}
