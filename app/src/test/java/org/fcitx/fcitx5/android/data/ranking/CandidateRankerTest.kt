/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item B: the 26-key ranking kernel, tested through the only method the candidate layer calls —
 * `score(preedit, text)`.
 *
 * Alignment is injected so the tests exercise the scoring maths without the handwriting asset, and
 * the memory/context collaborators are built from tiny fakes.
 */
class CandidateRankerTest {

    private val fixedNow = 1_700_000_000_000L

    /** Reads `hangzhou`, ranks `杭州` above `含`, and treats the rest of the test words as aligned. */
    private val hangzhouAlignment: (String, String) -> Double = { _, word ->
        when (word) {
            "含" -> SyllableAligner.MISALIGNED
            else -> SyllableAligner.ALIGNED
        }
    }

    private fun newRanker(
        contextScorer: ContextScorer? = null,
        memory: UserCandidateRanker? = null,
        frequencyOf: ((String) -> Double)? = null,
        alignment: (String, String) -> Double = hangzhouAlignment,
    ): DefaultCandidateRanker = DefaultCandidateRanker(
        contextScorer = contextScorer,
        memory = memory,
        frequencyOf = frequencyOf,
        alignment = alignment,
        clock = { fixedNow },
    )

    @Test
    fun hangzhouScoresAboveHan() {
        val ranker = newRanker()
        val hangzhou = ranker.score("hangzhou", "杭州")
        val han = ranker.score("hangzhou", "含")
        assertTrue("杭州=$hangzhou must beat 含=$han", hangzhou > han)
        // The single character is also shorter and misaligned, so the gap is wide.
        assertTrue("gap=${hangzhou - han} must stay wide", hangzhou - han > 1.2)
    }

    @Test
    fun contextChangesTheOrder() {
        val model = object : ContextScorer.LanguageModel {
            override fun id(word: String): Int = when (word) {
                "杭州" -> 1
                "西湖" -> 2
                "西葫" -> 3
                else -> -1
            }

            override fun unigram(id: Int): Float = 0f

            override fun normalizedBigram(previousId: Int, nextId: Int): Float =
                if (previousId == 1 && nextId == 2) 3.0f else 0f
        }
        val scorer = ContextScorer(model = model, enabled = true)
        val ranker = newRanker(contextScorer = scorer)
        ranker.updatePreviousText("杭州")

        val westLake = ranker.score("xihu", "西湖")
        val westGourd = ranker.score("xihu", "西葫")
        assertTrue("context must lift 西湖 ($westLake) over 西葫 ($westGourd)", westLake > westGourd)

        // Without a previous text the two are indistinguishable for this ranker.
        ranker.updatePreviousText(null)
        assertEquals(ranker.score("xihu", "西湖"), ranker.score("xihu", "西葫"), 1e-9)
    }

    @Test
    fun rareSingleCharacterIsPenalisedBelowMinusFour() {
        val ranker = newRanker(alignment = { _, _ -> SyllableAligner.ALIGNED })
        val score = ranker.score("xin", "鑫")
        assertTrue("a 生僻字 must score below -4, was $score", score < -4.0)
        assertTrue(score <= DefaultCandidateRanker.RARE_PENALTY + 0.5)
        // The common character keeps its small positive length prior.
        assertTrue(ranker.score("de", "的") > 0.0)
    }

    @Test
    fun lengthPriorOrdersTwoThreeAndSingleCharacterWords() {
        val ranker = newRanker()
        assertTrue(ranker.lengthTerm("杭州") > ranker.lengthTerm("杭州人"))
        assertTrue(ranker.lengthTerm("杭州人") > ranker.lengthTerm("杭"))
        assertEquals(1.0, ranker.lengthTerm("杭州"), 0.0)
        assertEquals(0.75, ranker.lengthTerm("杭州人"), 0.0)
        assertEquals(0.35, ranker.lengthTerm("杭"), 0.0)
    }

    @Test
    fun frequencyLiftsTheKnownWord() {
        val ranker = newRanker(frequencyOf = { word -> if (word == "杭州") 500_000.0 else 0.0 })
        // ln(1 + 500_000) / ln(1 + 1_000_000) is close to, but below, 1.
        assertTrue(ranker.frequencyTerm("杭州") > 0.9)
        assertEquals(0.0, ranker.frequencyTerm("含"), 0.0)
        assertTrue(ranker.score("hangzhou", "杭州") > newRanker(frequencyOf = null).score("hangzhou", "杭州"))
    }

    @Test
    fun memoryLiftsTheLearnedWord() {
        val storage = MapStorage()
        val usage = UserCandidateRanker(storage = storage, clock = { fixedNow })
        usage.record("西湖", "xihu", UserCandidateRanker.Kind.SELECT)
        val ranker = newRanker(memory = usage)

        val learned = ranker.score("xihu", "西湖")
        val other = ranker.score("xihu", "西葫")
        assertTrue("learned word must win ($learned vs $other)", learned > other)
        assertEquals(0.06, learned - other, 1e-6)
    }

    @Test
    fun blankPreeditHasNoAlignmentPenalty() {
        val ranker = newRanker(alignment = { _, _ -> SyllableAligner.MISALIGNED })
        assertEquals(0.0, ranker.alignmentTerm("", "杭州"), 0.0)
        assertEquals(DefaultCandidateRanker.WEIGHT_LENGTH * 0.35, ranker.score("", "杭"), 1e-9)
    }

    @Test
    fun nonFiniteInputsNeverLeakIntoTheScore() {
        val ranker = newRanker(frequencyOf = { Double.NaN })
        assertEquals(0.0, ranker.frequencyTerm("杭州"), 0.0)
        assertTrue(ranker.score("hangzhou", "杭州").isFinite())
    }

    @Test
    fun defaultAlignerNeverThrowsWithoutTheApplication() {
        // The 2-arg SyllableAligner default reads the handwriting asset through `appContext`; in a
        // plain JVM test that load fails. `score` must swallow it and keep a finite number, because
        // CandidateLayers turns a non-finite score into "keep the engine order".
        val ranker = DefaultCandidateRanker(clock = { fixedNow })
        assertTrue(ranker.score("hangzhou", "杭州").isFinite())
    }

    @Test
    fun isRareOnlyGatesSingleCjkCharacters() {
        assertFalse(RareCharacters.isRare("的"))
        assertFalse(RareCharacters.isRare("杭州"))
        assertFalse(RareCharacters.isRare("a"))
        assertFalse(RareCharacters.isRare(""))
        assertTrue(RareCharacters.isRare("龘"))
        assertTrue(RareCharacters.isRare("鑫"))
        // Supplementary plane CJK (extension B) counts as one code point and is always rare.
        assertTrue(RareCharacters.isRare("\uD840\uDC00"))
    }

    @Test
    fun exactCoverageOutranksAMisalignedCandidate() {
        val ranker = DefaultCandidateRanker(
            alignment = { _, word -> if (word == "杭州") 0.0 else SyllableAligner.MISALIGNED }
        )
        assertTrue(ranker.score("hangzhou", "杭州") > ranker.score("hangzhou", "含"))
        assertEquals(DefaultCandidateRanker.ALIGNED_BONUS, ranker.alignmentTerm("hangzhou", "杭州"), 1e-9)
        assertEquals(DefaultCandidateRanker.UNALIGNED_TERM, ranker.alignmentTerm("hangzhou", "含"), 1e-9)
    }

    @Test
    fun alignmentTiersAreStableForInjectedPenalties() {
        val ranker = DefaultCandidateRanker(
            alignment = { _, word ->
                when (word) {
                    "甲" -> 0.0
                    "乙" -> -0.25
                    "丙" -> SyllableAligner.MISALIGNED
                    else -> SyllableAligner.UNKNOWN_READING
                }
            }
        )
        assertEquals(DefaultCandidateRanker.ALIGNED_BONUS, ranker.alignmentTerm("x", "甲"), 1e-9)
        assertEquals(-0.25, ranker.alignmentTerm("x", "乙"), 1e-9)
        assertEquals(DefaultCandidateRanker.UNALIGNED_TERM, ranker.alignmentTerm("x", "丙"), 1e-9)
    }

    @Test
    fun twoSyllableInputPrefersATwoCharacterWord() {
        val ranker = DefaultCandidateRanker()
        // pixin reads pi-xin: 皮新 (2 chars) covers it, 去皮新 (3 chars) cannot.
        assertTrue(ranker.score("pixin", "皮新") > ranker.score("pixin", "去皮新"))
    }

    @Test
    fun singleKeyPrefersASingleCharacter() {
        val ranker = DefaultCandidateRanker()
        // 一键 `k`：单字「可」应排在「昆明/快手/肯德基」这类词前面。
        val char = ranker.score("k", "可")
        val twoChar = ranker.score("k", "昆明")
        val longWord = ranker.score("k", "肯德基")
        assertTrue("single char $char should beat 昆明 $twoChar", char > twoChar)
        assertTrue("two char $twoChar should beat 肯德基 $longWord", twoChar > longWord)
    }

    @Test
    fun curatedPhraseBonusOnlyAppliesToThePhraseTable() {
        val ranker = DefaultCandidateRanker(phraseWords = { it == "等等" })
        assertEquals(DefaultCandidateRanker.PHRASE_BONUS, ranker.phraseBonus("等等"), 1e-9)
        assertEquals(0.0, ranker.phraseBonus("灯灯"), 1e-9)
    }

    @Test
    fun curatedPhraseBeatsTheCoincidentalBigram() {
        // 同一读音下词频代理分不出「灯灯」和「等等」，短语表必须先出声。
        val ranker = DefaultCandidateRanker(phraseWords = { it == "等等" })
        val phrase = ranker.score("dengdeng", "等等")
        val nonsense = ranker.score("dengdeng", "灯灯")
        assertTrue("等等 $phrase should beat 灯灯 $nonsense", phrase > nonsense)
    }

    @Test
    fun phraseBonusIsInertWithoutTheTable() {
        val ranker = DefaultCandidateRanker(phraseWords = { false })
        assertEquals(0.0, ranker.phraseBonus("等等"), 1e-9)
    }

    private class MapStorage : UserCandidateRanker.Storage {
        private var content: String? = null

        override fun read(): String? = content

        override fun write(content: String) {
            this.content = content
        }
    }
}
