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
    @Test fun guardRejectsMeaningChanges() {
        for ((raw, wrong) in listOf(
            "我不想取消明天的预约" to "我想取消明天的预约。",
            "请退128.50元" to "请退12850元。",
            "订单AB-037" to "订单AB-073。",
            "去沃集鲜" to "去我家。",
            "明天下午三点" to "后天下午四点。",
            "不要取消" to "不，要取消。",
            "取消吗？" to "取消吗？。",
            "还有三十元" to "还有三，十元。"
        )) assertEquals(raw, VoicePunctuation.resolve(raw, { wrong }, { it }))
    }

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
