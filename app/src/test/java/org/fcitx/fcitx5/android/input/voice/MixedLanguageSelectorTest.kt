// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MixedLanguageSelectorTest {

    private fun hyp(language: String, text: String, confidence: Double = 0.0) =
        MixedLanguageSelector.Hypothesis(language, text, confidence)

    @Test
    fun chineseWinsWhenConfidenceIsClose() {
        val chosen = MixedLanguageSelector.pick(
            listOf(
                hyp("cn", "今天天气不错", 0.62),
                hyp("en", "hello there", 0.65)
            ),
            prefer = "cn"
        )
        assertEquals("cn", chosen?.language)
        assertEquals("今天天气不错", chosen?.text)
    }

    @Test
    fun englishStillWinsWhenClearlyBetter() {
        val chosen = MixedLanguageSelector.pick(
            listOf(
                hyp("cn", "你好", 0.30),
                hyp("en", "hello world", 0.90)
            ),
            prefer = "cn"
        )
        assertEquals("en", chosen?.language)
    }

    @Test
    fun withoutConfidenceHanShareDecides() {
        val chosen = MixedLanguageSelector.pick(
            listOf(
                hyp("en", "ok"),
                hyp("cn", "你好世界")
            ),
            prefer = "cn"
        )
        assertEquals("cn", chosen?.language)
    }

    @Test
    fun blankHypothesesAreIgnored() {
        assertNull(MixedLanguageSelector.pick(emptyList(), prefer = "cn"))
        val chosen = MixedLanguageSelector.pick(
            listOf(hyp("cn", "  "), hyp("en", "hello", 0.4)),
            prefer = "cn"
        )
        assertEquals("en", chosen?.language)
    }

    @Test
    fun chineseWinsEvenWithAModerateConfidenceGap() {
        val chosen = MixedLanguageSelector.pick(
            listOf(
                hyp("cn", "今天天气不错", 0.45),
                hyp("en", "hello there", 0.75)
            ),
            prefer = "cn"
        )
        assertEquals("cn", chosen?.language)
    }

    @Test
    fun englishPlaceholderLosesWhenChineseTextIsProduced() {
        val chosen = MixedLanguageSelector.pick(
            listOf(
                hyp("cn", "我们去吃饭", 0.0),
                hyp("en", "we go eat", 0.0)
            ),
            prefer = "cn"
        )
        assertEquals("cn", chosen?.language)
    }
}
