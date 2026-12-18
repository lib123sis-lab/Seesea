/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.lm.BigramScorer

import org.junit.Assert.assertEquals
import org.junit.Test

class PinyinHomophoneBigramTest {
    private val syllables = mapOf(
        '我' to listOf("wo"), '们' to listOf("men"),
        '在' to listOf("zai"), '加' to listOf("jia"), '家' to listOf("jia"),
        '说' to listOf("shuo"),
    )

    private fun corrector(
        entries: List<PinyinHomophoneCorrector.Entry>,
        scorer: BigramScorer?,
        w2: Double,
    ) = PinyinHomophoneCorrector(
        syllables,
        entries.groupBy { entry -> entry.word.map { syllables.getValue(it).single() }.joinToString("'") },
        scorer,
        1.0,
        w2,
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
            val previous = wordsById[prev]
            val following = wordsById[next]
            return pairs[previous to following] ?: 0f
        }
    }

    @Test
    fun zeroWeightKeepsLegacyResult() {
        val entries = listOf(PinyinHomophoneCorrector.Entry("在家", 3.1))
        val scorer = FakeScorer(
            listOf("我", "们", "在", "加", "家", "在家"),
            mapOf(("我" to "在") to 0f),
        )
        val corrected = corrector(entries, scorer, 0.0).correct("我们在加")
        assertEquals("我们在家", corrected)
    }

    @Test
    fun bigramContextCanVetoTheVocabularyWord() {
        val entries = listOf(PinyinHomophoneCorrector.Entry("在家", 3.1))
        val scorer = FakeScorer(
            listOf("我", "们", "在", "加", "家", "在家"),
            mapOf(("们" to "在") to 40f),
        )
        val corrected = corrector(entries, scorer, 1.2).correct("我们在加")
        assertEquals("我们在加", corrected)
    }

    @Test
    fun bigramContextCanConfirmTheVocabularyWord() {
        val entries = listOf(PinyinHomophoneCorrector.Entry("在家", 3.1))
        val scorer = FakeScorer(
            listOf("我", "们", "在", "加", "家", "在家"),
            mapOf(("们" to "在家") to 40f),
        )
        val corrected = corrector(entries, scorer, 1.2).correct("我们在加")
        assertEquals("我们在家", corrected)
    }
}
