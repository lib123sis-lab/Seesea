/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.lm.BigramScorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceNBestTest {

    private class FakeScorer(
        private val ids: Map<Char, Int>,
        private val unigrams: Map<Int, Float> = emptyMap(),
        private val bigrams: Map<Pair<Int, Int>, Float> = emptyMap(),
    ) : BigramScorer {
        override fun id(word: String): Int = ids[word.firstOrNull()] ?: -1
        override fun unigram(id: Int): Float = unigrams[id] ?: 0f
        override fun normalizedBigram(prev: Int, next: Int): Float = bigrams[prev to next] ?: 0f
    }

    private val pronunciations = mapOf(
        '你' to "ni", '尼' to "ni", '泥' to "ni",
        '好' to "hao", '嚎' to "hao",
    )

    private fun hotwords(vararg lines: String) =
        AsrHotwords.parse(lines.toList()) { pronunciations[it] }

    @Test
    fun blankTextStaysUntouched() {
        assertEquals("", VoiceNBest.rerank("", 0.9f, null, null, null))
        assertTrue(VoiceNBest.candidates("  ", 0.9f, null, null, null).isEmpty())
    }

    @Test
    fun withoutEvidenceTheRecognizerTextIsKept() {
        assertEquals("你好", VoiceNBest.rerank("你好", 0f, null, null, null))
        val candidates = VoiceNBest.candidates("你好", 0f, null, null, null)
        assertEquals(1, candidates.size)
        assertEquals("asr", candidates[0].source)
    }

    @Test
    fun unusableAcousticEvidenceCannotRewriteTheRecognizerText() {
        val scorer = FakeScorer(
            ids = mapOf('你' to 0, '尼' to 1, '好' to 2),
            unigrams = mapOf(0 to 0f, 1 to -2f, 2 to 0f),
            bigrams = mapOf((0 to 2) to 2f, (1 to 2) to -2f),
        )
        val hot = hotwords("你好\tni hao\t1.4")
        for (confidence in listOf(0f, -0.1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals("尼好", VoiceNBest.rerank("尼好", confidence, scorer, hot, null))
        }
        assertEquals("你好", VoiceNBest.rerank("尼好", 0.9f, scorer, hot, null))
    }
    @Test
    fun hotwordRewriteWinsWhenTheLanguageModelAgrees() {
        val scorer = FakeScorer(
            ids = mapOf('你' to 0, '尼' to 1, '好' to 2),
            unigrams = mapOf(0 to 0f, 1 to -2f, 2 to 0f),
            bigrams = mapOf((0 to 2) to 2f, (1 to 2) to -2f),
        )
        val hot = hotwords("你好\tni hao\t1.4")
        assertEquals("你好", VoiceNBest.rerank("尼好", 0.9f, scorer, hot, null))
        val candidates = VoiceNBest.candidates("尼好", 0.9f, scorer, hot, null)
        assertEquals("你好", candidates.first().text)
        assertEquals("hotword", candidates.first().source)
    }

    @Test
    fun blacklistedHotwordNeverBecomesTheWinner() {
        val hot = hotwords("尼好\tni hao\t-1.0")
        assertEquals("尼好", VoiceNBest.rerank("尼好", 0.9f, null, hot, null))
    }

    @Test
    fun aStrongLanguageModelBeatsAWeakHotwordRewrite() {
        val scorer = FakeScorer(
            ids = mapOf('你' to 0, '尼' to 1, '好' to 2),
            unigrams = mapOf(0 to -3f, 1 to 0f, 2 to 0f),
            bigrams = mapOf((0 to 2) to -3f, (1 to 2) to 3f),
        )
        val hot = hotwords("你好\tni hao\t0.1")
        assertEquals("尼好", VoiceNBest.rerank("尼好", 0.9f, scorer, hot, null))
    }

    @Test
    fun tieKeepsTheRecognizerTextFirst() {
        val candidates = VoiceNBest.candidates("你好", 0.5f, null, null, null)
        assertEquals("你好", candidates.first().text)
        assertEquals("asr", candidates.first().source)
    }

    @Test
    fun atMostFiveCandidatesAreReturned() {
        val hot = hotwords(
            "你好\tni hao\t1.4",
            "泥嚎\tni hao\t1.2",
        )
        val candidates = VoiceNBest.candidates("尼好", 0.9f, null, hot, null)
        assertTrue(candidates.size <= VoiceNBest.MAX_CANDIDATES)
        assertEquals(candidates.map { it.text }.distinct().size, candidates.size)
    }
}
