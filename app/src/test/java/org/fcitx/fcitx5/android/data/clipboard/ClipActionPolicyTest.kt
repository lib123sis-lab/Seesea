/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import org.fcitx.fcitx5.android.data.clipboard.ClipActionPolicy.ClipAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipActionPolicyTest {

    private fun actions(text: String) = ClipActionPolicy.actionsFor(text)

    @Test
    fun mobileNumberYieldsOnlyCall() {
        assertEquals(listOf(ClipAction.CALL), actions("13800138000"))
        assertEquals(listOf(ClipAction.CALL), actions("  13800138000  "))
        // 7 位固话与 15 位上限都在范围内；6 位与 16 位越界，按「不猜」放弃。
        assertEquals(listOf(ClipAction.CALL), actions("1234567"))
        assertEquals(listOf(ClipAction.CALL), actions("123456789012345"))
        assertEquals(emptyList<ClipAction>(), actions("123456"))
        assertEquals(emptyList<ClipAction>(), actions("1234567890123456"))
        assertEquals("tel:13800138000", ClipActionPolicy.telUri("13800138000"))
        assertNull(ClipActionPolicy.telUri("138 0013 8000"))
    }

    @Test
    fun emailIsNotGuessedIntoAnotherAction() {
        assertEquals(emptyList<ClipAction>(), actions("user@example.com"))
        // 本地部分全是数字也不算电话，含 @ 但形态不完整的片段同样不猜。
        assertEquals(emptyList<ClipAction>(), actions("13800138000@example.com"))
        assertEquals(emptyList<ClipAction>(), actions("abc@def"))
    }

    @Test
    fun schemeAndBareDomainLinksYieldOpen() {
        assertEquals(listOf(ClipAction.OPEN), actions("https://example.com/a?b=1"))
        assertEquals(listOf(ClipAction.OPEN), actions("http://example.com"))
        assertEquals(listOf(ClipAction.OPEN), actions("example.com"))
        assertEquals(listOf(ClipAction.OPEN), actions("www.example.com/search?q=中文"))
        // 没有 scheme 也没有顶级域，不当链接。
        assertEquals(emptyList<ClipAction>(), actions("example"))
        assertEquals(emptyList<ClipAction>(), actions("3.14"))
    }

    @Test
    fun browserIntentUsesAnAbsoluteHttpOrHttpsUri() {
        assertEquals("https://example.invalid", ClipActionPolicy.webUri("example.invalid"))
        assertEquals("https://www.example.invalid/a?b=1", ClipActionPolicy.webUri(" www.example.invalid/a?b=1 "))
        assertEquals("http://example.invalid/KeepCase", ClipActionPolicy.webUri("HTTP://example.invalid/KeepCase"))
        assertNull(ClipActionPolicy.webUri("mailto:user@example.invalid"))
        assertNull(ClipActionPolicy.webUri("example"))
    }

    @Test
    fun plainTextYieldsNothing() {
        assertEquals(emptyList<ClipAction>(), actions("今天下午三点开会"))
        assertEquals(emptyList<ClipAction>(), actions(""))
        assertEquals(emptyList<ClipAction>(), actions("   "))
    }

    @Test
    fun addressYieldsMap() {
        assertEquals(listOf(ClipAction.MAP), actions("北京市朝阳区建国路88号"))
        assertEquals(listOf(ClipAction.MAP), actions("上海市南京东路 100 号 3 楼"))
        // 线索词有，但整条不足 6 个字符：太短，不认作地址。
        assertEquals(emptyList<ClipAction>(), actions("幸福路"))
    }

    @Test
    fun overlongDigitRunIsNotANumber() {
        // 16 位以上通常是卡号/订单号，不是电话。
        assertEquals(emptyList<ClipAction>(), actions("6222021234567890123"))
        assertNull(ClipActionPolicy.telUri("6222021234567890123"))
    }

    @Test
    fun numberWithSpacesIsNotGuessed() {
        // 带空格的号码形态可读，但不是「纯数字」，按不猜边界交还用户。
        assertEquals(emptyList<ClipAction>(), actions("138 0013 8000"))
        assertEquals(emptyList<ClipAction>(), actions("138-0013-8000"))
        assertNull(ClipActionPolicy.telUri("138 0013 8000"))
        // 只为确认这些输入确实不含别的线索词，避免测试因误判通过。
        assertTrue(actions("138 0013 8000").isEmpty())
    }
}
