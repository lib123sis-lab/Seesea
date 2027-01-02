// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates.Chip
import org.junit.Assert.*
import org.junit.Test

/** Feed the ranking stages the same inputs as a fresh frame and a delayed segment refresh. */
class NineKeyPageRankingTest {
    private val prefix = Chip("你好", 0, "64426", "62")
    private val row = listOf("你好吗", "你好")

    private fun rank(
        digits: String = "6442662",
        words: List<String> = row,
        chips: List<Chip> = listOf(prefix),
        exact: List<String> = emptyList(),
        reading: String? = null,
        corrections: List<AdaptiveCorrection.Hit> = emptyList(),
        hidden: Set<String> = emptySet(),
    ): NineKeyPageRanking.RankedPage {
        val host = NineKeyPageRanking.Host(
            session = NineKeySessionBuffer().also { it.replaceDigits(digits) },
            hiddenWords = { hidden },
            readingDigits = { if (it == "你好") "64426" else digits },
            corrections = { code, eligible ->
                assertEquals(digits, code)
                if (eligible) corrections else emptyList()
            },
            currentLearningSession = { null },
            pinnedWords = { emptyList() },
            orderPinned = { _, candidates -> candidates },
            filterWords = { candidates ->
                if (hidden.isEmpty()) candidates else candidates.filterNot(hidden::contains)
            },
            isHidden = hidden::contains,
            sharedMove = { _, _ -> error("No active learning session") },
            selectionSlots = { _, _ -> error("No active learning session") },
            literalFallback = { code, _ -> listOf("原样上屏：$code") },
        )
        val recall = NineKeyRecall(
            digits, NineKeySyllables(emptyMap()), NineKeySplitChoices.Recall(emptyList(), 0, null),
            null, null, { null }, reading, emptyMap(), CommonReadings.build(emptySequence()),
            { null }, { true }, words,
        )
        val hints = NineKeyHints(emptyList(), null, emptyList(), null, null, emptyList(), null, null)
        val sentences = NineKeySentenceWords(
            emptyList(), words, emptyList(), exact, null, words, words, emptyList(),
        )
        val strip = NineKeyStrip(emptyList(), null, null, chips, exact.firstOrNull(), words)
        val spelling = NineKeySpellings(
            reading, emptyList(), emptyList(), CommonReadings.NONE, emptyList(), null, words, words, hashSetOf(),
        )
        val preedit = NineKeyPreedit(null, null, reading != null, null, null, null)
        return NineKeyPageRanking(
            host, recall, hints, sentences, strip, spelling, preedit,
            pickedInitials = null, pickedReading = reading, pickedSegmentation = null,
            localSyllableOverride = null, lastCommittedWord = null, contextScoringOn = false,
        ).rank()
    }

    @Test fun lateSegmentWithWholeWordLabelDoesNotReplaceFullCommit() {
        val exact = listOf(row.first())
        val first = rank(chips = emptyList(), exact = exact)
        val late = rank(chips = listOf(Chip(row.first(), 0, "64426", "62"), prefix), exact = exact)
        assertEquals(row, first.orderedPublished)
        assertEquals(first.orderedPublished, late.orderedPublished)
        assertSame(prefix, late.publishedChips.single())
        assertEquals("62", late.publishedChips.single().remainingDigits)
    }

    @Test fun onlyNewVisibleCorrectionsReceiveCorrectionCallbacks() {
        fun hit(word: String) = AdaptiveCorrection.Hit(word, "6442662", 86, 1, emptyList(), false, false)
        val added = hit("你好吗呀")
        val hits = listOf(hit("你好"), hit("已隐藏"), added)
        val page = rank(corrections = hits, hidden = setOf("已隐藏"))
        assertEquals(row + added.word, page.orderedPublished)
        assertSame(added, page.added.single())
        assertSame(prefix, page.publishedChips.single())

        val locked = rank(reading = "nihaoma", corrections = hits)
        assertSame(row, locked.orderedPublished)
        assertTrue(locked.broadPool)
        assertTrue(locked.added.isEmpty())
    }

    @Test fun exactOperatorReplacesPartialActionsAndUsesMatchingPreview() {
        val page = rank("3298426", listOf("大于", "大于号"), listOf(Chip("大于", 0, "3298", "426")))
        assertEquals(listOf("大于号", ">"), page.orderedPublished)
        assertEquals("da yu hao", page.peerReading)
        assertTrue(page.publishedChips.isEmpty())
    }

    @Test fun finalFilteringDoesNotResurrectHiddenWords() {
        val page = rank(chips = emptyList(), hidden = row.toSet())
        assertEquals(listOf("原样上屏：6442662"), page.orderedPublished)
        assertFalse(page.broadPool)
    }
}
