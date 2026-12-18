// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.voice

import org.fcitx.fcitx5.android.input.voice.MixedLanguageSelector
import org.fcitx.fcitx5.android.input.voice.MixedLanguageSelector.Hypothesis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MixedLanguageSelectorTest {

    @Test fun emptyHypothesesPickNothing() {
        assertNull(MixedLanguageSelector.pick(emptyList()))
        assertNull(MixedLanguageSelector.pick(listOf(Hypothesis("cn", "   "), Hypothesis("wu", ""))))
    }

    @Test fun longerChineseWinsOverShortEnglish() {
        val picked = MixedLanguageSelector.pick(
            listOf(Hypothesis("cn", "今天天气不错"), Hypothesis("en", "hello"))
        )
        assertEquals("cn", picked?.language)
        assertEquals("今天天气不错", picked?.text)
    }

    @Test fun chineseBeatsLatinAtEqualLength() {
        val picked = MixedLanguageSelector.pick(
            listOf(Hypothesis("en", "abcd"), Hypothesis("cn", "天气很好"))
        )
        assertEquals("cn", picked?.language)
    }

    @Test fun dialectModelWinsWhenItHearsMore() {
        val picked = MixedLanguageSelector.pick(
            listOf(Hypothesis("cn", "我要吃"), Hypothesis("wu", "我要吃夜宵"))
        )
        assertEquals("wu", picked?.language)
        assertEquals("我要吃夜宵", picked?.text)
    }

    @Test fun tieFallsBackToThePreferredLanguage() {
        val picked = MixedLanguageSelector.pick(
            listOf(Hypothesis("wu", "你好"), Hypothesis("cn", "你好")), prefer = "cn"
        )
        assertEquals("cn", picked?.language)
        val other = MixedLanguageSelector.pick(
            listOf(Hypothesis("wu", "你好"), Hypothesis("cn", "你好")), prefer = "wu"
        )
        assertEquals("wu", other?.language)
    }

    @Test fun decoderConfidenceBeatsRawLength() {
        val picked = MixedLanguageSelector.pick(
            listOf(
                Hypothesis("cn", "今天", confidence = 0.21),
                Hypothesis("en", "hello world", confidence = 0.93)
            )
        )
        assertEquals("en", picked?.language)
        assertEquals("hello world", picked?.text)
    }

    @Test fun equalConfidenceStillFallsBackToScore() {
        val picked = MixedLanguageSelector.pick(
            listOf(
                Hypothesis("en", "hello", confidence = 0.5),
                Hypothesis("cn", "今天天气不错", confidence = 0.5)
            )
        )
        assertEquals("cn", picked?.language)
    }

    @Test fun confidenceIsKeptOnTheScoredResult() {
        val picked = MixedLanguageSelector.pick(listOf(Hypothesis("cn", "你好", confidence = 0.42)))
        assertEquals(0.42, picked!!.confidence, 1e-9)
    }
}
