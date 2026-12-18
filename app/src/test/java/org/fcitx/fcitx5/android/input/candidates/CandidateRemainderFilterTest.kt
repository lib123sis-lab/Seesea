package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * m02387 B: after committing 候选 the remaining code is `shuchu`; the engine may still answer
 * 候选输出/候选数出 for the whole run. Those re-spellings must be dropped while the genuine
 * remainder candidates survive.
 */
class CandidateRemainderFilterTest {

    private fun drop(
        candidate: String,
        committedText: String = "候选",
        committedCode: String = "houxuan",
        remainingCode: String = "shuchu",
    ) = CandidateRemainderFilter.shouldDrop(candidate, committedText, committedCode, remainingCode)

    @Test
    fun dropsCandidatesThatReSpellTheCommittedHead() {
        assertTrue(drop("候选输出"))
        assertTrue(drop("候选数出"))
    }

    @Test
    fun keepsCandidatesForTheRemainingCode() {
        assertFalse(drop("输出"))
        assertFalse(drop("数出"))
    }

    @Test
    fun keepsTheExactCommittedSegment() {
        assertFalse(drop("候选"))
    }

    @Test
    fun neverFiltersWithoutARemainderCode() {
        assertFalse(drop("候选输出", remainingCode = ""))
    }

    @Test
    fun neverFiltersWithoutACommittedSegment() {
        assertFalse(drop("候选输出", committedText = ""))
    }

    @Test
    fun keepsWhenTheRemainderReSpellsTheCommittedCode() {
        assertFalse(drop("候选输出", remainingCode = "houxuanshuchu"))
    }

    @Test
    fun committedCodeComparisonIsCaseInsensitive() {
        assertFalse(
            CandidateRemainderFilter.shouldDrop(
                "候选输出", "候选", "HouXuan", "HOUXUANshuchu"
            )
        )
    }

    @Test
    fun keepsCandidatesThatDoNotContainTheCommittedSegment() {
        assertFalse(drop("输入"))
        assertFalse(drop(""))
    }
}
