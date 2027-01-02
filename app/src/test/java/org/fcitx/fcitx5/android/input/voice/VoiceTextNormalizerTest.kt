/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTextNormalizerTest {
    @Test
    fun preservesScriptBoundariesOutsideTheCommonHanRange() {
        assertEquals("㐀中文〇", VoiceTextNormalizer.compactChinese("㐀 中 文 〇"))
        assertEquals("中文 あ 文", VoiceTextNormalizer.compactChinese("中 文 あ 文"))
    }


    @Test
    fun joinedHanTokensLoseTheirSpaces() {
        assertEquals("时间照我嘴菜与经营", VoiceTextNormalizer.compactChinese("时 间 照 我 嘴 菜 与 经 营"))
    }

    @Test
    fun spacesBeforeHanPunctuationAreDropped() {
        assertEquals("开心。", VoiceTextNormalizer.compactChinese("开心 。"))
        assertEquals("你好，世界", VoiceTextNormalizer.compactChinese("你好， 世界"))
    }

    @Test
    fun latinTextKeepsItsSpaces() {
        assertEquals("hello world", VoiceTextNormalizer.compactChinese("hello world"))
    }

    @Test
    fun mixedScriptKeepSeparatorSpaces() {
        assertEquals("用 Vosk 识别", VoiceTextNormalizer.compactChinese("用 Vosk 识别"))
        assertEquals("中文 ABC 中文", VoiceTextNormalizer.compactChinese("中文 ABC 中文"))
    }

    @Test
    fun surroundingWhitespaceIsTrimmed() {
        assertEquals("你好世界", VoiceTextNormalizer.compactChinese(" 你好 世界 "))
        assertEquals("", VoiceTextNormalizer.compactChinese("   "))
    }
}
