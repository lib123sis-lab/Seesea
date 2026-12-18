/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Exercises the branch selection between the optional neural punctuation pack and the
 * deterministic rule punctuator. Loading the ONNX model itself is device/native work, so these
 * tests inject both sides through [VoicePunctuation.resolve].
 */
class VoicePunctuationTest {

    private val rulesOnly = { text: String -> "$text。" }

    @Test
    fun withoutPackTheRulePunctuatorStillFinishesTheText() {
        val result = VoicePunctuation.resolve(
            "今天天气怎么样",
            neural = { null },
            rules = rulesOnly
        )
        assertEquals("今天天气怎么样。", result)
    }

    @Test
    fun withPackTheNeuralResultWins() {
        val result = VoicePunctuation.resolve(
            "今天天气怎么样",
            neural = { "今天天气怎么样？" },
            rules = rulesOnly
        )
        assertEquals("今天天气怎么样？", result)
    }

    @Test
    fun blankNeuralOutputFallsBackToRules() {
        assertEquals(
            "我们下午三点开会。",
            VoicePunctuation.resolve("我们下午三点开会", neural = { "   " }, rules = rulesOnly)
        )
        assertEquals(
            "我们下午三点开会。",
            VoicePunctuation.resolve("我们下午三点开会", neural = { "" }, rules = rulesOnly)
        )
    }

    @Test
    fun blankInputIsReturnedUnchangedAndNeverReachesEitherPunctuator() {
        var called = false
        val result = VoicePunctuation.resolve(
            "   ",
            neural = { called = true; "x" },
            rules = { called = true; "y" }
        )
        assertEquals("   ", result)
        assertFalse(called)
    }

    @Test
    fun neuralFailureSurfacesAsNullAndRulesTakeOver() {
        // punctuate() returns null on native errors; resolve must not distinguish that from a
        // missing pack, so a transient inference failure cannot lose the final punctuation.
        val result = VoicePunctuation.resolve(
            "这个功能非常好用",
            neural = { null },
            rules = { "这个功能非常好用，但是还有点小问题。" }
        )
        assertEquals("这个功能非常好用，但是还有点小问题。", result)
    }
}
