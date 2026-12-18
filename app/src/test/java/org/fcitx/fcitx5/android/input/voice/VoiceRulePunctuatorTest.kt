/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceRulePunctuatorTest {
    @Test fun acronymsRespectWordAndLineBoundaries() {
        assertEquals("用GPU和CPU，不改gpu2或g\npu",
            VoiceHotwordNormalizer.normalize("用g p u和cpu，不改gpu2或g\npu", listOf("GPU","CPU")))
    }

    @Test
    fun addsChineseFullStop() {
        assertEquals("你好。", VoiceRulePunctuator.finish("cn", "你好"))
    }

    @Test
    fun addsQuestionMarkForQuestionEnding() {
        assertEquals("你吃了吗？", VoiceRulePunctuator.finish("cn", "你吃了吗"))
        assertEquals("为什么会这样？", VoiceRulePunctuator.finish("cn", "为什么会这样"))
    }

    @Test
    fun doesNotDuplicateTerminalPunctuation() {
        assertEquals("你好！", VoiceRulePunctuator.finish("cn", "你好！"))
        assertEquals("真的吗？", VoiceRulePunctuator.finish("cn", "真的吗？"))
    }

    @Test
    fun turnsSpokenCommaIntoPunctuation() {
        assertEquals("你好，世界。", VoiceRulePunctuator.finish("cn", "你好逗号世界"))
    }

    @Test
    fun turnsTrailingSpokenPeriodIntoPunctuation() {
        assertEquals("你好。", VoiceRulePunctuator.finish("cn", "你好句号"))
    }

    @Test
    fun keepsOrdinaryWordContainingPunctuationName() {
        assertEquals("请按句号键。", VoiceRulePunctuator.finish("cn", "请按句号键"))
    }

    @Test
    fun supportsSpokenNewline() {
        assertEquals("第一行\n第二行。", VoiceRulePunctuator.finish("cn", "第一行换行第二行"))
    }

    @Test
    fun insertsCommaBeforeDiscourseMarker() {
        assertEquals("我不知道，然后他说。", VoiceRulePunctuator.finish("cn", "我不知道然后他说"))
    }

    @Test
    fun keepsShortPhraseTogether() {
        assertEquals("然后呢？", VoiceRulePunctuator.finish("cn", "然后呢"))
    }

    @Test
    fun englishGetsSentencePunctuation() {
        assertEquals("hello.", VoiceRulePunctuator.finish("en", "hello"))
        assertEquals("how are you?", VoiceRulePunctuator.finish("en", "how are you"))
    }

    @Test
    fun blankInputStaysBlank() {
        assertEquals("", VoiceRulePunctuator.finish("cn", "   "))
        assertEquals("", VoiceRulePunctuator.finish("en", ""))
    }

    @Test
    fun finishIsIdempotent() {
        val once = VoiceRulePunctuator.finish("cn", "我不知道然后他说")
        assertEquals(once, VoiceRulePunctuator.finish("cn", once))
    }

    @Test
    fun normalizesLatinHotwordCasingAndSpaces() {
        val words = listOf("DeepSeek", "OpenAI")
        assertEquals("DeepSeek is here.", VoiceRulePunctuator.finish("en", "deep seek is here", words))
        assertEquals("我用OpenAI。", VoiceRulePunctuator.finish("cn", "我用open ai", words))
    }

    @Test
    fun doesNotRewriteInsideLongerLatinWord() {
        assertEquals("DeepSeeker is here.", VoiceRulePunctuator.finish("en", "DeepSeeker is here", listOf("DeepSeek")))
    }

    @Test
    fun chineseHotwordIsNotFuzzilyRewritten() {
        assertEquals("温州妹妹。", VoiceRulePunctuator.finish("cn", "温州妹妹", listOf("娒娒")))
    }

    @Test
    fun hotwordNormalizerKeepsOrdinaryText() {
        assertEquals("hello world", VoiceHotwordNormalizer.normalize("hello world", emptyList()))
    }
}
