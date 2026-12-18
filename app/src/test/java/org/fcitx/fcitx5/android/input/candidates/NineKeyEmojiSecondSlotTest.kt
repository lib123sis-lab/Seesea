/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * D-03：`xs`(97)→🤣 / `xk`(95)→😂 / `sk`(75)→🤔 这三条两字母表情缩写走独立白名单，
 * 固定占候选条第 2 槽，且不降低全局缩写门槛——所以只有白名单里的两位码才命中，
 * 白名单外的两位数（`66` 等）仍归尾部追加。
 */
class NineKeyEmojiSecondSlotTest {

    private val builtin = NineKeyEmoji.forBuiltinAliasTests()

    /** `sk` 的表情只在资产表里，用带 75 条目的实例模拟已加载的 `t9-emoji.tsv`。 */
    private val withAsset = NineKeyEmoji.forTests(mapOf("75" to listOf("🤔")))

    private val chinese = listOf("星爸", "辛巴", "新八", "心吧")

    @Test
    fun builtinTwoLetterAbbreviationIsPinnedRightAfterTheFirstCandidate() {
        assertEquals(
            listOf("星爸", "🤣", "辛巴", "新八", "心吧"),
            builtin.pinSecondSlot(chinese, "97"),
        )
    }

    @Test
    fun otherBuiltinAbbreviationWorksToo() {
        assertEquals(listOf("星爸", "😂", "辛巴"), builtin.pinSecondSlot(listOf("星爸", "辛巴"), "95"))
    }

    @Test
    fun codesThatAreNotTwoDigitsAreLeftAlone() {
        // 只有两位码才可能是缩写；三位码（975 等）保持尾部追加的旧行为。
        assertEquals(chinese, builtin.pinSecondSlot(chinese, "975"))
        assertEquals(chinese, builtin.pinSecondSlot(chinese, "9"))
        assertEquals(chinese, builtin.pinSecondSlot(chinese, ""))
    }

    @Test
    fun twoDigitCodesOutsideTheWhitelistAreLeftAlone() {
        // 97/95 之外的真实两位码很常见，不能被当成表情缩写。
        assertEquals(chinese, builtin.pinSecondSlot(chinese, "66"))
        assertNull(builtin.shortAbbreviationEmoji("66"))
    }

    @Test
    fun t9EmojiAssetCodesDoNotQualifyForThePinnedSlot() {
        // 白名单是显式列举：资产表里有的其它数字码（66/🐶）不能借着「表里有」就抢第 2 槽。
        val asset = NineKeyEmoji.forTests(mapOf("66" to listOf("🐶")))
        assertEquals(chinese, asset.pinSecondSlot(chinese, "66"))
        assertNull(asset.shortAbbreviationEmoji("66"))
    }

    @Test
    fun sikaoAbbreviationPinsTheThinkingEmoji() {
        // sk/sikao → 75 → 🤔（D-03 白名单新增条目，表情来自 t9-emoji.tsv 而不是内置短语表）。
        assertEquals(listOf("星爸", "🤔", "辛巴", "新八", "心吧"), withAsset.pinSecondSlot(chinese, "75"))
        assertEquals("🤔", withAsset.shortAbbreviationEmoji("75"))
    }

    @Test
    fun whitelistedCodeWithoutLoadedAssetDegradesToNoEmoji() {
        // 资产没加载（首次启动前/文件缺失）时不能凭空造表情，也不该影响中文候选。
        assertNull(builtin.shortAbbreviationEmoji("75"))
        assertEquals(chinese, builtin.pinSecondSlot(chinese, "75"))
    }

    @Test
    fun singleCandidateStillGetsTheEmojiAppended() {
        assertEquals(listOf("星爸", "🤣"), builtin.pinSecondSlot(listOf("星爸"), "97"))
        assertEquals(listOf("🤣"), builtin.pinSecondSlot(emptyList(), "97"))
    }

    @Test
    fun alreadyPinnedListIsReturnedUnchanged() {
        val words = listOf("星爸", "🤣", "辛巴")
        assertSame(words, builtin.pinSecondSlot(words, "97"))
    }
}
