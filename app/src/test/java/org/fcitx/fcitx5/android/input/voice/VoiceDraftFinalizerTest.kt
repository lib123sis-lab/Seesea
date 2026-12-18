package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceDraftFinalizerTest {
    @Test fun finalizesAllSegmentsFromThisRecording() {
        var draft = "之前。"
        val start = draft.length
        draft = VoiceTextFormatter.appendFinal("cn", draft, "你好逗号")
        draft = VoiceTextFormatter.appendFinal("cn", draft, "世界换行")
        assertEquals("之前。你好，世界\n", VoiceDraftFinalizer.finish(draft, start) { VoiceRulePunctuator.finish("cn", it) })
    }
    @Test fun emptyFinalSegmentStillFinalizesEarlierCompletedSegment() {
        val draft = VoiceTextFormatter.appendFinal("cn", "", "你好逗号世界")
        assertEquals("你好，世界。", VoiceDraftFinalizer.finish(draft, 0) { VoiceRulePunctuator.finish("cn", it) })
    }
    @Test fun ordinaryPunctuationWordsRemainLiteral() {
        assertEquals("请按句号键。", VoiceRulePunctuator.finish("cn", "请按句号键"))
    }
    @Test fun spokenCommandsSelectRulePathAndPreserveNewline() {
        assertTrue(VoiceRulePunctuator.hasSpokenCommands("你好逗号世界换行"))
        assertFalse(VoiceRulePunctuator.hasSpokenCommands("请按句号键"))
        assertEquals("你好，世界\n", VoiceRulePunctuator.finish("cn", "你好逗号世界换行"))
    }
    @Test fun consecutiveSpokenCommaAndNewlineSurvive() {
        assertEquals("你好，\n世界。", VoiceRulePunctuator.finish("cn", "你好逗号换行世界"))
    }
}
