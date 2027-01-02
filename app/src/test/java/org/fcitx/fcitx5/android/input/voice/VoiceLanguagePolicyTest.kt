/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLanguagePolicyTest {

    @Test
    fun withdrawnDialectModesFallBackToChinese() {
        assertEquals("cn", VoiceLanguagePolicy.effectiveLanguage("wu"))
        assertEquals("cn", VoiceLanguagePolicy.effectiveLanguage("mixed"))
    }

    @Test
    fun supportedLanguagesPassThrough() {
        assertEquals("cn", VoiceLanguagePolicy.effectiveLanguage("cn"))
        assertEquals("en", VoiceLanguagePolicy.effectiveLanguage("en"))
    }

    @Test
    fun onlyChineseSupportsTermNormalization() {
        assertTrue(VoiceLanguagePolicy.supportsChineseTerms("cn"))
        assertFalse(VoiceLanguagePolicy.supportsChineseTerms("en"))
        assertFalse(VoiceLanguagePolicy.supportsChineseTerms("wu"))
    }

    @Test
    fun chineseKeepsEnglishCompanionModel() {
        assertEquals("en", VoiceLanguagePolicy.companionLanguage("cn"))
        assertNull(VoiceLanguagePolicy.companionLanguage("en"))
        assertNull(VoiceLanguagePolicy.companionLanguage("wu"))
    }

    @Test fun recognitionHintBelongsToTheRequestedKeyboard() {
        for (language in listOf("cn", "wu", "mixed")) assertEquals("zh", VoiceLanguagePolicy.recognitionHint(language))
        for (language in listOf("en", "ja", "ko", "yue", "bilingual")) assertEquals("auto", VoiceLanguagePolicy.recognitionHint(language))
    }

    @Test fun chineseLayoutsIncludeDirectCodeBoards() {
        val chinese = setOf(KeyboardMode.Pinyin26, KeyboardMode.Pinyin9, KeyboardMode.Handwriting,
            KeyboardMode.Wubi, KeyboardMode.Stroke, KeyboardMode.Xiaohe, KeyboardMode.Ziranma, KeyboardMode.Microsoft)
        for (board in KeyboardMode.entries) {
            val language = VoiceLanguagePolicy.forKeyboard(board.id)
            assertEquals(board.name, if (board in chinese) "zh" else "auto", VoiceLanguagePolicy.recognitionHint(language))
        }
    }
}
