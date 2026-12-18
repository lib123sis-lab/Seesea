package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.pinyin.KbkyFirstCandidate
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KbkyFirstCandidateTest {
    private fun p(key: String, order: Int, text: String) = PinyinCustomPhrase(key, order, text)

    @Test fun createsMissingDefaultWithoutTouchingOtherWords() {
        val existing = listOf(p("wzdl", 1, "我知道了"), p("kb", -1, "禁用"), p("by", 2, "不要"))
        val repaired = KbkyFirstCandidate.repair(existing)
        assertEquals(existing, repaired.take(existing.size))
        assertEquals(p("kbky", 1, "可不可以"), repaired.last())
        assertTrue(KbkyFirstCandidate.alreadyCorrect(repaired))
    }

    @Test fun missingTargetShiftsExistingKbkyRanksWithoutCollision() {
        val input = listOf(
            p("kbky", 1, "看不看呀"),
            p("other", 1, "其它"),
            p("kbky", 2, "可不可用"),
            p("kbky", -3, "禁用短语")
        )
        val result = KbkyFirstCandidate.repair(input)
        assertEquals(p("kbky", 2, "看不看呀"), result[0])
        assertEquals(input[1], result[1])
        assertEquals(p("kbky", 3, "可不可用"), result[2])
        assertEquals(input[3], result[3])
        assertEquals(p("kbky", 1, "可不可以"), result.last())
        assertEquals(result, KbkyFirstCandidate.repair(result))
    }

    @Test fun putsExpectedFirstWithoutDeletingOtherKbkyPhrases() {
        val input = listOf(
            p("kbky", 1, "看不看呀"),
            p("wzdl", 1, "我知道了"),
            p("kbky", 3, "可不可以"),
            p("kbky", 2, "可不可用"),
            p("kbky", -1, "旧禁用项")
        )
        val result = KbkyFirstCandidate.repair(input)
        assertEquals(p("kbky", 1, "可不可以"), result[2])
        assertEquals(p("kbky", 2, "看不看呀"), result[0])
        assertEquals(p("kbky", 3, "可不可用"), result[3])
        assertEquals(input[1], result[1])
        assertEquals(input[4], result[4])
        assertEquals(input.size, result.size)
        assertEquals(result, KbkyFirstCandidate.repair(result))
    }

    @Test fun explicitActionCanRestoreDisabledTargetAndNotAffectOtherKeys() {
        val input = listOf(p("kbky", -2, "可不可以"), p("kbky", -1, "我禁用的别项"), p("code", 1, "编码"))
        val result = KbkyFirstCandidate.repair(input)
        assertEquals(p("kbky", 1, "可不可以"), result[0])
        assertEquals(input[1], result[1])
        assertEquals(input[2], result[2])
        assertFalse(KbkyFirstCandidate.alreadyCorrect(input))
        assertTrue(KbkyFirstCandidate.alreadyCorrect(result))
    }

    @Test fun prefersEnabledDuplicateOverDisabledTarget() {
        val input = listOf(
            p("kbky", -3, "可不可以"),
            p("kbky", 2, "可不可以"),
            p("kbky", 1, "看不看呀"),
            p("other", 1, "其它")
        )
        val result = KbkyFirstCandidate.repair(input)
        assertEquals(input[0], result[0])
        assertEquals(p("kbky", 1, "可不可以"), result[1])
        assertEquals(p("kbky", 2, "看不看呀"), result[2])
        assertEquals(input[3], result[3])
        assertEquals(result, KbkyFirstCandidate.repair(result))
    }

    @Test fun preservesSparseUserRanksWhenExpectedIsAlreadyFirst() {
        val input = listOf(
            p("kbky", 1, "可不可以"),
            p("kbky", 5, "看不看呀"),
            p("other", 1, "其它"),
            p("kbky", 10, "可不可用"),
            p("kbky", -2, "已禁用")
        )
        assertEquals(input, KbkyFirstCandidate.repair(input))
        assertTrue(KbkyFirstCandidate.alreadyCorrect(input))
    }

    @Test fun resolvesConflictingRankOneWithoutDeletingDuplicates() {
        val input = listOf(
            p("kbky", 1, "可不可以"),
            p("kbky", 1, "看不看呀"),
            p("kbky", -1, "旧禁用项"),
            p("other", 7, "其它")
        )
        val result = KbkyFirstCandidate.repair(input)
        assertEquals(p("kbky", 1, "可不可以"), result[0])
        assertEquals(p("kbky", 2, "看不看呀"), result[1])
        assertEquals(input[2], result[2])
        assertEquals(input[3], result[3])
        assertEquals(result, KbkyFirstCandidate.repair(result))
    }

    @Test fun idempotentWhenOnlyExpectedKbkyAlreadyRankOne() {
        val existing = listOf(p("kbky", 1, "可不可以"), p("other", 2, "其它"))
        assertEquals(existing, KbkyFirstCandidate.repair(existing))
    }
}
