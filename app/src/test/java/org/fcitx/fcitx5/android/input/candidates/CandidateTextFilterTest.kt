package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedDedup
import org.fcitx.fcitx5.android.input.bar.PreeditRemainder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateTextFilterTest {

    @Test
    fun plainNumbersAreFiltered() {
        assertTrue(CandidateTextFilter.isPureNumber("2026"))
        assertTrue(CandidateTextFilter.isPureNumber("0"))
    }

    @Test
    fun thousandsSeparatorsAreStillNumbers() {
        assertTrue(CandidateTextFilter.isPureNumber("9,898"))
        assertTrue(CandidateTextFilter.isPureNumber("1 000 000"))
    }

    @Test
    fun formattedDatesAreNotPureNumbers() {
        assertFalse(CandidateTextFilter.isPureNumber("2026-11-25"))
        assertFalse(CandidateTextFilter.isPureNumber("-5"))
    }

    @Test
    fun wordsAndBlankAreNotNumbers() {
        assertFalse(CandidateTextFilter.isPureNumber("hangzhou"))
        assertFalse(CandidateTextFilter.isPureNumber(""))
        assertFalse(CandidateTextFilter.isPureNumber("   "))
    }

    @Test
    fun remainderContractionDropsNumbersAndCommittedHead() {
        // m03074 2: the query key is pinyinQuery(afterLastHanzi(...)), never the full preedit.
        val contracted = ExpandedDedup.pinyinQuery(PreeditRemainder.afterLastHanzi("你好shuchu123"))
        assertEquals("shuchu", contracted)
    }
}
