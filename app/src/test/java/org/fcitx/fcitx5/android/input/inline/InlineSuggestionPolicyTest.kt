// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.input.inline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G9 的核心保证：只有“剪贴板里一条长度合适的普通文本”才会变成内联建议；
 * 空/空白/超长/密码框/没有焦点一律不提供，且展示层永远拿不到超长字符串。
 */
class InlineSuggestionPolicyTest {
    @Test fun previewNeverSplitsAnEmojiAtTheBoundary() {
        assertEquals("0123456789…", InlineSuggestionPolicy.label("0123456789😀abcd"))
    }


    // --- shouldOffer：不该提供的场景 -----------------------------------------

    @Test
    fun nullTextIsRejected() {
        assertFalse(InlineSuggestionPolicy.shouldOffer(null, hasFocusEditor = true, isPassword = false))
    }

    @Test
    fun emptyTextIsRejected() {
        assertFalse(InlineSuggestionPolicy.shouldOffer("", hasFocusEditor = true, isPassword = false))
    }

    @Test
    fun blankTextIsRejected() {
        assertFalse(InlineSuggestionPolicy.shouldOffer(" \n\t \u3000 ", hasFocusEditor = true, isPassword = false))
    }

    @Test
    fun overlongTextIsRejected() {
        val exactlyMax = "a".repeat(InlineSuggestionPolicy.MAX_CHARS)
        assertTrue(InlineSuggestionPolicy.shouldOffer(exactlyMax, hasFocusEditor = true, isPassword = false))
        assertFalse(
            InlineSuggestionPolicy.shouldOffer(
                "a".repeat(InlineSuggestionPolicy.MAX_CHARS + 1),
                hasFocusEditor = true,
                isPassword = false
            )
        )
    }

    @Test
    fun passwordFieldIsRejected() {
        assertFalse(InlineSuggestionPolicy.shouldOffer("hello", hasFocusEditor = true, isPassword = true))
    }

    @Test
    fun noFocusEditorIsRejected() {
        assertFalse(InlineSuggestionPolicy.shouldOffer("hello", hasFocusEditor = false, isPassword = false))
    }

    @Test
    fun normalTextIsOffered() {
        assertTrue(InlineSuggestionPolicy.shouldOffer("hello", hasFocusEditor = true, isPassword = false))
        assertTrue(InlineSuggestionPolicy.shouldOffer("  多行\n文本  ", hasFocusEditor = true, isPassword = false))
    }

    // --- snippet：内容整形 ----------------------------------------------------

    @Test
    fun snippetTrimsAndCollapsesWhitespace() {
        assertEquals("a b c", InlineSuggestionPolicy.snippet("  a\n\n b\t\tc  "))
    }

    @Test
    fun snippetTruncatesLongTextKeepingBothEnds() {
        val text = "start" + "x".repeat(InlineSuggestionPolicy.MAX_CHARS) + "end"
        val snippet = InlineSuggestionPolicy.snippet(text)
        assertEquals(InlineSuggestionPolicy.MAX_CHARS, snippet.length)
        assertTrue(snippet.startsWith("start"))
        assertTrue(snippet.endsWith("end"))
        assertTrue(snippet.contains("\u2026"))
    }

    // --- label：短标签 --------------------------------------------------------

    @Test
    fun labelIsShortAndEllipsized() {
        val label = InlineSuggestionPolicy.label("a".repeat(InlineSuggestionPolicy.MAX_LABEL_CHARS + 1))
        assertEquals(InlineSuggestionPolicy.MAX_LABEL_CHARS, label.length)
        assertTrue(label.endsWith("\u2026"))
    }

    @Test
    fun shortLabelIsUntouched() {
        assertEquals("剪贴板", InlineSuggestionPolicy.label(" 剪贴板 "))
    }
}
