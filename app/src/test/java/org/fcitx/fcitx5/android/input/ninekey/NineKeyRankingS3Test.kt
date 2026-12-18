/*
 * Copyright (C) 2026 Penguin Lexicon
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking as CoreRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure unit tests for the S3 context layer. No Android or asset access: every signal is a fake,
 * so the tests pin the arithmetic and the on/off switches rather than the model contents.
 */
class NineKeyRankingS3Test {

    private fun ranked(word: String, score: Double, code: String = "53"): CoreRanking.Ranked =
        CoreRanking.Ranked(word = word, code = code, score = score, source = CoreRanking.Source.EXACT)

    private fun bigram(pairs: Map<Pair<String, String>, Float>): NineKeyBigramScorer =
        object : NineKeyBigramScorer {
            override fun id(word: String): Int = -1
            override fun unigram(id: Int): Float = -1f
            override fun normalizedBigram(previous: String, next: String): Float =
                pairs[previous to next] ?: 0f
        }

    @Test
    fun offKeepsCoreOrderAndScores() {
        val input = listOf(ranked("音乐", 1.0), ranked("快乐", 0.98))
        val out = NineKeyRanking.rerank(
            input,
            NineKeyRanking.Signals(
                previousWord = "我",
                predictions = listOf("快乐"),
                bigram = bigram(mapOf(("我" to "快乐") to 1f)),
                usage = { 1.0 }
            ),
            NineKeyRanking.Options.OFF
        )
        assertEquals(listOf("音乐", "快乐"), out.map { it.word })
        assertEquals(input[0].score, out[0].finalScore, 1e-9)
        assertEquals(0.0, out[0].boost, 1e-9)
    }

    @Test
    fun predictionBoostLiftsFirstPrediction() {
        val input = listOf(ranked("音乐", 1.0), ranked("快乐", 1.05))
        val out = NineKeyRanking.rerank(
            input,
            NineKeyRanking.Signals(previousWord = "听", predictions = listOf("音乐"))
        )
        assertEquals("音乐", out[0].word)
        assertTrue("boost=${out[0].boost}", out[0].boost > 0.0)
        assertTrue(out[0].finalScore > input[0].score)
    }

    @Test
    fun bigramPosteriorLiftsObservedPair() {
        val input = listOf(ranked("快乐", 1.0), ranked("音乐", 1.02))
        val out = NineKeyRanking.rerank(
            input,
            NineKeyRanking.Signals(
                previousWord = "生日",
                bigram = bigram(mapOf(("生日" to "快乐") to 0.9f))
            )
        )
        assertEquals("快乐", out[0].word)
    }

    @Test
    fun usageWeightAppliesOnlyOnce() {
        val input = listOf(ranked("音乐", 1.0))
        val out = NineKeyRanking.rerank(
            input,
            NineKeyRanking.Signals(usage = { 0.5 })
        )
        assertEquals(1.0 * (1.0 + 0.30 * 0.5), out[0].finalScore, 1e-9)
        assertEquals(listOf("usage=0.50"), out[0].reasons)
    }

    @Test
    fun polyphoneAmbiguityIsPenalizedWithoutContext() {
        val index = NineKeyPolyphoneIndex.parse("乐\tle,yue,lao")
        val keyOf: (String) -> String? = { _ -> "53" }
        val input = listOf(ranked("乐", 1.0, code = "53"), ranked("了", 0.99, code = "53"))
        val out = NineKeyRanking.rerank(
            input,
            NineKeyRanking.Signals(polyphone = index, keyOfSyllable = keyOf)
        )
        val le = out.first { it.word == "乐" }
        assertTrue("乐 should be penalized: ${le.reasons}", le.reasons.contains("polyphone-ambiguous"))
        // 了 is not polyphonic in the frozen table, so it keeps its score and overtakes 乐.
        assertEquals("了", out[0].word)
    }

    @Test
    fun polyphoneIsRewardedWhenPredictionStartsWithTheCharacter() {
        val index = NineKeyPolyphoneIndex.parse("乐\tle,yue,lao")
        val keyOf: (String) -> String? = { _ -> "53" }
        val input = listOf(ranked("乐", 1.0, code = "53"))
        val out = NineKeyRanking.rerank(
            input,
            NineKeyRanking.Signals(
                previousWord = "喜欢",
                predictions = listOf("乐观"),
                polyphone = index,
                keyOfSyllable = keyOf
            )
        )
        assertEquals("乐", out[0].word)
        assertTrue(out[0].reasons.contains("polyphone-ok"))
        assertTrue(out[0].boost > 0.0)
    }

    @Test
    fun polyphoneIndexParsesHeaderAndDeduplicates() {
        val index = NineKeyPolyphoneIndex.parse(
            """
            # polyphonic characters: char<TAB>reading1,reading2,...
            南	nan,na,nan
            和	he,huo
            """.trimIndent()
        )
        assertEquals(2, index.size)
        assertEquals(listOf("nan", "na"), index.readingsOf('南'))
        assertTrue(index.isPolyphonic('南'))
        assertTrue(!index.isPolyphonic('了'))
        assertEquals(
            listOf("nan"),
            index.readingsForCode('南', "626") { reading -> if (reading == "nan") "626" else null }
        )
    }
}
