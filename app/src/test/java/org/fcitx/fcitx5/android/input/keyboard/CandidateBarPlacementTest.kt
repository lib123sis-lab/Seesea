/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for strip placement: plain hosts keep the preedit/candidate strip above the
 * keyboard, fullscreen-extract and browser omnibox hosts draw it inside the keyboard surface so it
 * cannot paint over page content.
 */
class CandidateBarPlacementTest {

    private val keyboardTop = 1000
    private val stripHeight = 40

    @Test
    fun localPreeditNeverMovesIntoTheCandidateBand() {
        for (bits in 0..15) {
            val signals = StripHostSignals(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0)
            val hostRenders = signals.fullscreenExtract || (signals.browserTextField && signals.uriVariation)
            assertEquals(hostRenders, CandidateBarPlacement.resolve(signals).insideKeyboard)
            for (floating in listOf(false, true)) for (height in listOf(-1, 0, stripHeight)) {
                val expected = StripPreeditLayout(height.coerceAtLeast(0), 0, floating || !hostRenders, 0)
                assertEquals(expected, CandidateBarPlacement.preeditLayout(signals, height, floating))
            }
        }
    }

    @Test
    fun normalHostKeepsStripAboveKeyboard() {
        val result = CandidateBarPlacement.resolve(StripHostSignals())

        assertEquals(StripPlacement.ABOVE_KEYBOARD, result.placement)
        assertFalse(result.insideKeyboard)
        assertTrue(result.hostCursorRectTrusted)
        assertEquals(960, result.topY(keyboardTop, stripHeight))
    }

    @Test
    fun fullscreenExtractMovesStripInsideKeyboard() {
        val result = CandidateBarPlacement.resolve(StripHostSignals(fullscreenExtract = true))

        assertEquals(StripPlacement.INSIDE_KEYBOARD, result.placement)
        assertTrue(result.insideKeyboard)
        assertEquals(keyboardTop, result.topY(keyboardTop, stripHeight))
    }

    @Test
    fun omniboxNoExtractUiMovesStripInsideKeyboard() {
        // Chrome omnibox: text field that asks the IME never to open its extract UI.
        val result = CandidateBarPlacement.resolve(
            StripHostSignals(browserTextField = true, uriVariation = true, noExtractUi = true)
        )

        assertEquals(StripPlacement.INSIDE_KEYBOARD, result.placement)
        assertEquals(keyboardTop, result.topY(keyboardTop, stripHeight))
    }

    @Test
    fun noExtractUiAloneStaysAboveKeyboard() {
        // vivo 设置搜索: imeOptions 带 IME_FLAG_NO_EXTRACT_UI, 但控件自己不画 composing text.
        // 真机 2026-12-04: 把它当"inside + 宿主自绘"会让预览拼音整串消失（候选正常、能打字）。
        val result = CandidateBarPlacement.resolve(StripHostSignals(noExtractUi = true))

        assertEquals(StripPlacement.ABOVE_KEYBOARD, result.placement)
        assertTrue(result.hostCursorRectTrusted)
    }

    @Test
    fun noExtractUiKeepsLocalPreeditRow() {
        val layout = CandidateBarPlacement.preeditLayout(StripHostSignals(noExtractUi = true), stripHeight)

        assertTrue("plain NO_EXTRACT_UI host must keep the local preedit row", layout.drawLocalPreedit)
        assertEquals(0, layout.preeditOffsetY)
        assertEquals(0, layout.maxPreeditHeight)
    }

    @Test
    fun browserUriFieldMovesStripInsideKeyboard() {
        val result = CandidateBarPlacement.resolve(
            StripHostSignals(browserTextField = true, uriVariation = true)
        )

        assertEquals(StripPlacement.INSIDE_KEYBOARD, result.placement)
    }

    @Test
    fun browserNormalTextFieldStaysAbove() {
        // A browser textarea / search box on a page keeps the ordinary behaviour.
        val result = CandidateBarPlacement.resolve(
            StripHostSignals(browserTextField = true, uriVariation = false)
        )

        assertEquals(StripPlacement.ABOVE_KEYBOARD, result.placement)
        assertEquals(960, result.topY(keyboardTop, stripHeight))
    }

    @Test
    fun uriVariationOutsideBrowserStaysAbove() {
        // Non-browser URI fields (e.g. an app's own search bar) are not page-overlay scenarios.
        val result = CandidateBarPlacement.resolve(
            StripHostSignals(browserTextField = false, uriVariation = true)
        )

        assertEquals(StripPlacement.ABOVE_KEYBOARD, result.placement)
    }

    @Test
    fun insideKeyboardPlacementNeverDrawsAboveKeyboardTop() {
        for (signals in listOf(
            StripHostSignals(fullscreenExtract = true),
            StripHostSignals(browserTextField = true, uriVariation = true),
        )) {
            val top = CandidateBarPlacement.resolve(signals).topY(keyboardTop, stripHeight)
            assertTrue("strip must start at or below the keyboard top", top >= keyboardTop)
        }
    }

    @Test
    fun insideKeyboardImpliesUntrustedCursorRectangle() {
        val inside = CandidateBarPlacement.resolve(StripHostSignals(fullscreenExtract = true))
        assertTrue(inside.insideKeyboard)
        assertFalse(inside.hostCursorRectTrusted)

        val above = CandidateBarPlacement.resolve(StripHostSignals())
        assertFalse(above.insideKeyboard)
        assertTrue(above.hostCursorRectTrusted)
    }

    @Test
    fun zeroStripHeightAndZeroKeyboardTop() {
        val above = CandidateBarPlacement.resolve(StripHostSignals())
        assertEquals(0, above.topY(0, 0))

        val inside = CandidateBarPlacement.resolve(StripHostSignals(fullscreenExtract = true))
        assertEquals(0, inside.topY(0, 0))
    }

    @Test
    fun stripKeepsAuxiliaryTextWhenCursorRectangleIsTrusted() {
        assertEquals(
            "候选shu chu",
            StripPreeditText.compose(auxUp = "候选", preedit = "shu chu", hostCursorRectTrusted = true)
        )
    }

    @Test
    fun stripDropsCommittedCharactersWhenCursorRectangleIsUntrusted() {
        // The reported bug: `候选shu chu` painted above the Chrome omnibox.
        assertEquals(
            "shu chu",
            StripPreeditText.compose(auxUp = "候选", preedit = "shu chu", hostCursorRectTrusted = false)
        )
    }

    @Test
    fun stripWithEmptyAuxiliaryTextIsUnchanged() {
        assertEquals(
            "shu chu",
            StripPreeditText.compose(auxUp = "", preedit = "shu chu", hostCursorRectTrusted = false)
        )
        assertEquals(
            "shu chu",
            StripPreeditText.compose(auxUp = "", preedit = "shu chu", hostCursorRectTrusted = true)
        )
    }

    @Test
    fun composingHostRowsNeverGrowTheStrip() {
        // The reported bug: an in-strip preedit row pushed the bar down onto the toolbar. Every
        // placement that is "inside the keyboard" is also a composing host (fullscreen extract or
        // browser omnibox), so the local row stays hidden and the band never grows.
        val layout = CandidateBarPlacement.preeditLayout(
            StripHostSignals(browserTextField = true, uriVariation = true),
            stripHeight
        )

        assertEquals(stripHeight, layout.stripHeight)
        assertEquals(0, layout.maxPreeditHeight)
        assertEquals(false, layout.drawLocalPreedit)
    }

    @Test
    fun composingHostHidesTheLocalPreeditRow() {
        // Chrome omnibox: the host paints the composing string, so the local row must stay hidden
        // instead of duplicating it below the bar.
        val layout = CandidateBarPlacement.preeditLayout(
            StripHostSignals(browserTextField = true, uriVariation = true, noExtractUi = true),
            stripHeight
        )

        assertFalse(layout.drawLocalPreedit)
        assertEquals(0, layout.preeditOffsetY)
        assertEquals(stripHeight, layout.stripHeight)
    }

    @Test
    fun normalHostStillDrawsPreeditAboveKeyboard() {
        val layout = CandidateBarPlacement.preeditLayout(StripHostSignals(), stripHeight)

        assertTrue(layout.drawLocalPreedit)
        assertEquals(0, layout.preeditOffsetY)
        assertEquals(0, layout.maxPreeditHeight)
        assertEquals(0, layout.preeditBottom)
    }

    @Test
    fun floatingPanelAlwaysDrawsLocalPreeditAboveItsKeys() {
        // v0.5.8 平板小窗反馈: 小窗里打字没有拼音预览. The floating panel is a compact surface the
        // host cannot paint into; none of the host signals may fold the pinyin row into the
        // candidate bar or hide it there.
        for (signals in listOf(
            StripHostSignals(),
            StripHostSignals(noExtractUi = true),
            StripHostSignals(fullscreenExtract = true),
            StripHostSignals(browserTextField = true, uriVariation = true),
        )) {
            val layout = CandidateBarPlacement.preeditLayout(signals, stripHeight, floating = true)
            assertTrue("floating must keep the pinyin row for $signals", layout.drawLocalPreedit)
            assertEquals(0, layout.preeditOffsetY)
            assertEquals(0, layout.maxPreeditHeight)
            assertEquals(0, layout.preeditBottom)
            assertEquals(stripHeight, layout.stripHeight)
        }
    }

    @Test
    fun floatingPanelWithoutCandidateBarStillShowsPreedit() {
        // hideOrdinaryBar reports a zero band; the pinyin row must survive that too.
        val layout = CandidateBarPlacement.preeditLayout(
            StripHostSignals(fullscreenExtract = true),
            stripHeight = 0,
            floating = true
        )

        assertTrue(layout.drawLocalPreedit)
        assertEquals(0, layout.preeditOffsetY)
        assertEquals(0, layout.maxPreeditHeight)
    }

    @Test
    fun dockedPlacementKeepsFoldingInsideHosts() {
        // Without the floating flag the previous desktop/tablet docked behaviour is unchanged.
        val inside = CandidateBarPlacement.preeditLayout(
            StripHostSignals(fullscreenExtract = true),
            stripHeight,
            floating = false
        )

        assertFalse(inside.drawLocalPreedit)
        assertEquals(0, inside.preeditOffsetY)

        val above = CandidateBarPlacement.preeditLayout(StripHostSignals(), stripHeight, floating = false)
        assertTrue(above.drawLocalPreedit)
    }
}
