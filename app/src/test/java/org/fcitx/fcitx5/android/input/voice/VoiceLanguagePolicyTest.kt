/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.voice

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
}
