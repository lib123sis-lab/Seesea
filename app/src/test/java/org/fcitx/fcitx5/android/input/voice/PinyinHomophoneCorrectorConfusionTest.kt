/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.lm.BigramScorer
import org.fcitx.fcitx5.android.data.lm.ConfusionSets

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PinyinHomophoneCorrectorConfusionTest {

    private val syllables = mapOf(
        '甲' to listOf("jia"),
        '乙' to listOf("jia"),
        '丙' to listOf("jia"),
    )

    private class FakeScorer(
        words: List<String>,
        private val pairs: Map<Pair<String, String>, Float>,
    ) : BigramScorer {
        private val ids = words.withIndex().associate { (index, word) -> word to index }
        private val wordsById = ids.entries.associate { (word, id) -> id to word }

        override fun id(word: String): Int = ids[word] ?: -1
        override fun unigram(id: Int): Float = 0f
        override fun normalizedBigram(prev: Int, next: Int): Float {
            val previous = wordsById[prev] ?: return 0f
            val following = wordsById[next] ?: return 0f
            return pairs[previous to following] ?: 0f
        }
    }

    private fun temp(content: String): File =
        File.createTempFile("confusion", ".tsv").apply {
            writeText(content)
            deleteOnExit()
        }

    private fun confusions(pinyin: String, stroke: String): ConfusionSets =
        ConfusionSets.loadFiles(temp(pinyin), temp(stroke))!!

    private fun corrector(
        scorer: BigramScorer,
        confusions: ConfusionSets,
        w2: Double = 1.2,
    ) = PinyinHomophoneCorrector(
        syllables,
        emptyMap(),
        scorer,
        1.0,
        w2,
        confusions,
    )

    @Test
    fun samePinyinSingleCharacterIsAcceptedWhenTheContextAgrees() {
        val scorer = FakeScorer(
            listOf("甲", "乙"),
            mapOf(("乙" to "乙") to 20f),
        )
        val corrector = corrector(scorer, confusions("甲\t乙\n", ""))

        assertEquals("乙乙乙乙", corrector.correct("甲乙乙乙"))
    }

    @Test
    fun sameStrokeDifferentSyllableIsNotACandidate() {
        val localSyllables = syllables + ('丙' to listOf("bing"))
        val scorer = FakeScorer(
            listOf("甲", "乙", "丙"),
            mapOf(("丙" to "乙") to 40f),
        )
        val corrector = PinyinHomophoneCorrector(
            localSyllables,
            emptyMap(),
            scorer,
            1.0,
            1.2,
            confusions("", "甲\t丙\n"),
        )

        // 丙 is visually similar but reads "bing"; it must never replace 甲.
        assertEquals("乙乙乙乙甲", corrector.correct("乙乙乙乙甲"))
    }

    @Test
    fun strokeCandidatesAreBlockedInTheFirstFourCharacters() {
        val scorer = FakeScorer(
            listOf("甲", "乙", "丙"),
            mapOf(("丙" to "乙") to 40f),
        )
        val corrector = corrector(scorer, confusions("", "甲\t丙\n"))

        assertEquals("甲乙乙乙", corrector.correct("甲乙乙乙"))
    }

    @Test
    fun strokeCandidatesAreAllowedAfterTheProperNamePrefix() {
        val scorer = FakeScorer(
            listOf("甲", "乙", "丙"),
            mapOf(("乙" to "丙") to 40f),
        )
        val corrector = corrector(scorer, confusions("", "甲\t丙\n"))

        assertEquals("乙乙乙乙丙", corrector.correct("乙乙乙乙甲"))
    }

    @Test
    fun zeroBigramWeightKeepsTheLegacyResult() {
        val scorer = FakeScorer(
            listOf("甲", "乙"),
            mapOf(("乙" to "乙") to 20f),
        )
        val corrector = corrector(scorer, confusions("甲\t乙\n", ""), w2 = 0.0)

        assertEquals("甲乙乙乙", corrector.correct("甲乙乙乙"))
    }

    @Test
    fun fuzzyPinyinNeighbourIsAcceptedWhenTheContextAgrees() {
        val localSyllables = mapOf('甲' to listOf("zi"), '乙' to listOf("zhi"))
        val scorer = FakeScorer(
            listOf("甲", "乙"),
            mapOf(("乙" to "乙") to 20f),
        )
        val corrector = PinyinHomophoneCorrector(
            localSyllables,
            emptyMap(),
            scorer,
            1.0,
            1.2,
            // A table without 甲/乙 keeps the exact-homophone path out of the way.
            confusions("丁\t戊\n", ""),
        )

        // "zi" and "zhi" are a fuzzy pair; the context (乙 乙) makes the rewrite worthwhile.
        assertEquals("乙乙乙乙", corrector.correct("甲乙乙乙"))
    }
}
