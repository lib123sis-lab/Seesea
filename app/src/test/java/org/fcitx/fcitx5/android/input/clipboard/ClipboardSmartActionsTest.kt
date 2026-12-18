/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.input.clipboard.ClipboardSmartActions.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G15 内核的保守判定：每一条正面用例都对应 [ClipboardSmartActions] 注释里的一条规则，
 * 反面用例用来锁住「不猜」的边界（裸域名、短号、单关键词地址、多行、超长）。
 */
class ClipboardSmartActionsTest {

    private fun actionOf(text: String) = ClipboardSmartActions.classify(text)?.action

    @Test
    fun httpsUrlGetsOpenLink() {
        val suggestion = ClipboardSmartActions.classify("https://example.com/path?a=1#b")
        assertEquals(Action.OPEN_LINK, suggestion?.action)
        assertEquals("打开", suggestion?.label)
        assertEquals("https://example.com/path?a=1#b", suggestion?.payload)
    }

    @Test
    fun httpUrlGetsOpenLink() {
        assertEquals(Action.OPEN_LINK, actionOf("http://example.com"))
    }

    @Test
    fun uppercaseSchemeStillGetsOpenLink() {
        assertEquals(Action.OPEN_LINK, actionOf("HTTPS://EXAMPLE.COM/A"))
    }

    @Test
    fun wwwPrefixGetsOpenLink() {
        assertEquals(Action.OPEN_LINK, actionOf("www.example.com"))
    }

    @Test
    fun bareDomainIsNotGuessedAsALink() {
        assertNull(ClipboardSmartActions.classify("example.com"))
        assertNull(ClipboardSmartActions.classify("192.168.1.1"))
    }

    @Test
    fun urlWinsOverEmbeddedEmailShape() {
        assertEquals(Action.OPEN_LINK, actionOf("https://user@example.com/inbox"))
    }

    @Test
    fun emailGetsWriteMail() {
        val suggestion = ClipboardSmartActions.classify("hello.world+tag@example.co.uk")
        assertEquals(Action.EMAIL, suggestion?.action)
        assertEquals("写邮件", suggestion?.label)
    }

    @Test
    fun emailWithNumericLocalPartStaysEmailInsteadOfPhone() {
        assertEquals(Action.EMAIL, actionOf("13800138000@example.com"))
    }

    @Test
    fun malformedEmailIsRejected() {
        assertNull(ClipboardSmartActions.classify("abc@def"))
        assertNull(ClipboardSmartActions.classify("a@b.c"))
        assertNull(ClipboardSmartActions.classify("@example.com"))
    }

    @Test
    fun plainMobileNumberGetsDial() {
        val suggestion = ClipboardSmartActions.classify("13800138000")
        assertEquals(Action.DIAL, suggestion?.action)
        assertEquals("拨号", suggestion?.label)
        assertEquals("13800138000", suggestion?.payload)
    }

    @Test
    fun phoneWithSpacesIsNormalized() {
        val suggestion = ClipboardSmartActions.classify("138 0013 8000")
        assertEquals(Action.DIAL, suggestion?.action)
        assertEquals("13800138000", suggestion?.payload)
    }

    @Test
    fun phoneWithCountryCodeAndDashesIsNormalized() {
        val suggestion = ClipboardSmartActions.classify("+86 138-0013-8000")
        assertEquals(Action.DIAL, suggestion?.action)
        assertEquals("+8613800138000", suggestion?.payload)
    }

    @Test
    fun landlineWithParenthesesGetsDial() {
        assertEquals(Action.DIAL, actionOf("(010) 1234 5678"))
    }

    @Test
    fun shortDigitRunIsNotAPhone() {
        assertNull(ClipboardSmartActions.classify("12345"))
        assertNull(ClipboardSmartActions.classify("1234"))
    }

    @Test
    fun overlongDigitRunIsNotAPhone() {
        assertNull(ClipboardSmartActions.classify("1234567890123456"))
    }

    @Test
    fun phoneWithLettersIsNotAPhone() {
        assertNull(ClipboardSmartActions.classify("1380013800a"))
        assertNull(ClipboardSmartActions.classify("+86 138-0013-8000x"))
    }

    @Test
    fun chineseAddressGetsMap() {
        val suggestion = ClipboardSmartActions.classify("北京市朝阳区建国路88号")
        assertEquals(Action.MAP, suggestion?.action)
        assertEquals("地图", suggestion?.label)
        assertEquals("北京市朝阳区建国路88号", suggestion?.payload)
    }

    @Test
    fun singleAddressKeywordIsNotAnAddress() {
        assertNull(ClipboardSmartActions.classify("建国路"))
        assertNull(ClipboardSmartActions.classify("88号"))
    }

    @Test
    fun multiLineTextIsNeverClassified() {
        assertNull(ClipboardSmartActions.classify("https://example.com\n第二行"))
        assertNull(ClipboardSmartActions.classify("北京市朝阳区\n建国路88号"))
        assertNull(ClipboardSmartActions.classify("13800138000\n13800138000"))
    }

    @Test
    fun overlongTextIsRejected() {
        val overLong = "https://example.com/" + "a".repeat(ClipboardSmartActions.MAX_LENGTH)
        assertTrue(overLong.length > ClipboardSmartActions.MAX_LENGTH)
        assertNull(ClipboardSmartActions.classify(overLong))
    }

    @Test
    fun exactlyMaxLengthIsStillAccepted() {
        val prefix = "https://example.com/"
        val text = prefix + "a".repeat(ClipboardSmartActions.MAX_LENGTH - prefix.length)
        assertEquals(ClipboardSmartActions.MAX_LENGTH, text.length)
        assertEquals(Action.OPEN_LINK, actionOf(text))
    }

    @Test
    fun surroundingWhitespaceIsTrimmedBeforeMatching() {
        val suggestion = ClipboardSmartActions.classify("  https://example.com  ")
        assertEquals(Action.OPEN_LINK, suggestion?.action)
        assertEquals("https://example.com", suggestion?.payload)
    }

    @Test
    fun blankTextHasNoSuggestion() {
        assertNull(ClipboardSmartActions.classify(""))
        assertNull(ClipboardSmartActions.classify("   "))
        assertNull(ClipboardSmartActions.classify("\n\n"))
    }

    @Test
    fun ordinaryProseStaysPlainText() {
        assertNull(ClipboardSmartActions.classify("今晚七点楼下见"))
        assertNull(ClipboardSmartActions.classify("订单已发货，请注意查收"))
    }
}
