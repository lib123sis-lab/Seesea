/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Beam search over per-syllable candidate lists.
 *
 * Most cases use [MapScores] so the expected winner is obvious from the fixture; two cases run the
 * shipping table to prove the decoder and the asset cooperate (`星/行` + `爸/吧` -> `行吧`,
 * `你/尼` + `好/号` -> `你好`).
 */
class SentenceDecoderTest {

    /** Deterministic stand-in for [WordBigram]. */
    private class MapScores(
        private val unigram: Map<String, Float> = emptyMap(),
        private val bigram: Map<Pair<String, String>, Float> = emptyMap(),
    ) : LmScores {
        override fun unigram(word: String): Float = unigram[word] ?: 0f
        override fun bigram(prev: String, word: String): Float = bigram[prev to word] ?: 0f
    }

    private fun assetFile(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/assets")
            if (candidate.isDirectory) return File(candidate, "ranking/word-bigram.bin")
            dir = dir.parentFile
        }
        throw IllegalStateException("app/src/main/assets not found")
    }

    @Test
    fun xingBaPrefersXingBa() {
        val table = WordBigram.load(assetFile())
        try {
            assertTrue(table.isLoaded)
            val decoded = SentenceDecoder(table).decode(
                listOf(
                    listOf("星", "行", "型", "形"),
                    listOf("爸", "吧", "八", "巴"),
                ),
            )
            assertTrue(decoded.isNotEmpty())
            assertEquals("行吧", decoded.first().text)
            assertEquals(listOf("行", "吧"), decoded.first().perWord)
        } finally {
            table.clear()
        }
    }

    @Test
    fun niHaoPrefersNiHao() {
        val table = WordBigram.load(assetFile())
        try {
            assertTrue(table.isLoaded)
            val decoded = SentenceDecoder(table).decode(
                listOf(
                    listOf("你", "尼", "泥"),
                    listOf("好", "号", "毫"),
                ),
            )
            assertEquals("你好", decoded.first().text)
        } finally {
            table.clear()
        }
    }

    @Test
    fun unseenTransitionsArePenalisedSoSeenOnesWin() {
        // 型巴 is unseen; without UNSEEN_BIGRAM_PENALTY its "free" 0 would beat the real 行→吧 pair.
        val scores = MapScores(
            unigram = mapOf("行" to -3f, "型" to -3f, "吧" to -4f, "巴" to -3f),
            bigram = mapOf(("行" to "吧") to -0.5f),
        )
        val decoded = SentenceDecoder(scores).decode(listOf(listOf("行", "型"), listOf("吧", "巴")))
        assertEquals("行吧", decoded.first().text)
    }

    @Test
    fun bigramDecidesBetweenTwoPhrases() {
        val scores = MapScores(
            unigram = mapOf("猫" to -2f, "狗" to -2f, "叫" to -2f),
            bigram = mapOf(("猫" to "叫") to -0.2f, ("狗" to "叫") to -1.6f),
        )
        val decoded = SentenceDecoder(scores).decode(listOf(listOf("狗", "猫"), listOf("叫")))
        assertEquals("猫叫", decoded.first().text)
    }

    @Test
    fun emptyInputsYieldsNothing() {
        val decoder = SentenceDecoder(MapScores())
        assertTrue(decoder.decode(emptyList()).isEmpty())
        assertTrue(decoder.decode(listOf(emptyList())).isEmpty())
        assertTrue(decoder.decode("", { emptyList() }).isEmpty())
        assertTrue(decoder.decode("6", { listOf("你") }).isEmpty())
    }

    @Test
    fun aSyllableWithNoCandidatesYieldsNothing() {
        val decoded = SentenceDecoder(MapScores()).decode(listOf(listOf("你"), emptyList()))
        assertTrue(decoded.isEmpty())
    }

    @Test
    fun resultsAreBoundedSortedAndCarryWords() {
        val decoder = SentenceDecoder(MapScores(), beamSize = 2)
        val decoded = decoder.decode(
            listOf(
                listOf("一", "二", "三", "四", "五"),
                listOf("号", "哥", "个"),
            ),
        )
        assertEquals(2, decoded.size)
        assertTrue(decoded[0].score >= decoded[1].score)
        for (entry in decoded) {
            assertEquals(entry.perWord.joinToString(""), entry.text)
            assertEquals(2, entry.perWord.size)
        }
    }

    @Test
    fun decoderWithoutScoresKeepsTheFirstCandidates() {
        val decoded = SentenceDecoder().decode(listOf(listOf("a", "b"), listOf("c", "d")))
        assertEquals("ac", decoded.first().text)
    }

    @Test
    fun scoresThatThrowDegradeToNeutral() {
        val hostile = object : LmScores {
            override fun unigram(word: String): Float = throw IllegalStateException("boom")
            override fun bigram(prev: String, word: String): Float = throw IllegalStateException("boom")
        }
        val decoded = SentenceDecoder(hostile).decode(listOf(listOf("你", "尼"), listOf("好", "号")))
        assertEquals("你好", decoded.first().text)
    }

    @Test
    fun digitsOverloadDecodesTwoDigitKeys() {
        val table = mapOf("64" to listOf("你"), "43" to listOf("好"))
        val decoded = SentenceDecoder().decode("6443") { key -> table[key].orEmpty() }
        assertEquals("你好", decoded.first().text)
        assertTrue(SentenceDecoder().decode("64") { emptyList() }.isEmpty())
    }

    @Test
    fun twentySyllablesDecodeUnderThirtyMilliseconds() {
        val scores = MapScores(unigram = (1..40).associate { "w$it" to -3f })
        val decoder = SentenceDecoder(scores)
        val syllables = List(20) { slot ->
            List(8) { index -> "w${slot + index * 3}" }
        }
        repeat(2) { decoder.decode(syllables) } // warm up the JIT
        val started = System.nanoTime()
        val decoded = decoder.decode(syllables)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
        assertTrue(decoded.isNotEmpty())
        assertTrue("20 syllables took $elapsedMs ms", elapsedMs < 30.0)
    }

    @Test
    fun duplicatesAndBlankCandidatesAreDropped() {
        val decoded = SentenceDecoder().decode(listOf(listOf("你", "你", ""), listOf("好")))
        assertEquals("你好", decoded.first().text)
        assertEquals(listOf("你", "好"), decoded.first().perWord)
    }

    /** Deterministic stand-in for [WordTrigram]. */
    private class MapTrigram(
        private val contexts: Set<Pair<String, String>> = emptySet(),
        private val scores: Map<Triple<String, String, String>, Float> = emptyMap(),
        private val hostile: Boolean = false,
    ) : TrigramScores {
        override fun trigram(first: String, second: String, word: String): Float {
            if (hostile) throw IllegalStateException("boom")
            return scores[Triple(first, second, word)] ?: 0f
        }

        override fun hasContext(first: String, second: String): Boolean {
            if (hostile) throw IllegalStateException("boom")
            return contexts.contains(first to second)
        }
    }

    @Test
    fun trigramReranksAPhraseWhenTheBigramTies() {
        // Every bigram is unseen and therefore equally penalised; only the 3-gram separates them.
        val trigram = MapTrigram(
            contexts = setOf("我" to "要", "你" to "要"),
            scores = mapOf(
                Triple("我", "要", "去") to -1.5f,
                Triple("你", "要", "去") to -0.1f,
            ),
        )
        val slots = listOf(listOf("我", "你"), listOf("要"), listOf("去"))
        assertEquals("我要去", SentenceDecoder().decode(slots).first().text)
        assertEquals("你要去", SentenceDecoder(trigram = trigram).decode(slots).first().text)
    }

    @Test
    fun unseenContinuationOfAKnownContextStaysNeutral() {
        // 我 要 is a known context but 去 was never seen after it; 你 要 去 is known and cheap.
        val trigram = MapTrigram(
            contexts = setOf("我" to "要", "你" to "要"),
            scores = mapOf(Triple("你", "要", "去") to -0.3f),
        )
        val slots = listOf(listOf("我", "你"), listOf("要"), listOf("去"))
        val baseline = SentenceDecoder().decode(slots).associateBy { it.text }
        val withTrigram = SentenceDecoder(trigram = trigram).decode(slots).associateBy { it.text }
        assertEquals(baseline.getValue("我要去").score, withTrigram.getValue("我要去").score, 0.0)
        assertTrue(withTrigram.getValue("你要去").score > withTrigram.getValue("我要去").score)
    }

    @Test
    fun unknownTrigramContextIsNeutral() {
        // 我 要 is unknown and stays neutral; evidence for 你 要 去 gives a bounded bonus.
        val trigram = MapTrigram(
            contexts = setOf("你" to "要"),
            scores = mapOf(Triple("你", "要", "去") to -0.3f),
        )
        val slots = listOf(listOf("我", "你"), listOf("要"), listOf("去"))
        assertEquals("你要去", SentenceDecoder(trigram = trigram).decode(slots).first().text)
    }

    @Test
    fun knownTrigramEvidenceDoesNotLoseToAnUnknownContext() {
        val trigram = MapTrigram(
            contexts = setOf("你" to "要"),
            scores = mapOf(Triple("你", "要", "去") to -0.3f),
        )
        val slots = listOf(listOf("我", "你"), listOf("要"), listOf("去"))
        assertEquals("我要去", SentenceDecoder().decode(slots).first().text)
        assertEquals("你要去", SentenceDecoder(trigram = trigram).decode(slots).first().text)
    }

    @Test
    fun rareAndInvalidTrigramValuesStayNeutralAndEvidenceIsBounded() {
        val tri = MapTrigram(scores = mapOf(
            Triple("甲", "乙", "丙") to -4f,
            Triple("丁", "乙", "丙") to -0.1f,
        ))
        val slots = listOf(listOf("甲", "丁", "戊"), listOf("乙"), listOf("丙"))
        val rows = SentenceDecoder(trigram = tri).decode(slots)
        assertEquals("丁乙丙", rows.first().text)
        val scores = rows.associate { it.text to it.score }
        assertEquals(scores.getValue("甲乙丙"), scores.getValue("戊乙丙"), 0.0)
        assertTrue(scores.getValue("丁乙丙") - scores.getValue("戊乙丙") <= 1.0)
    }

    @Test
    fun aThrowingTrigramDegradesToTheBigramOrder() {
        val trigram = MapTrigram(hostile = true)
        val slots = listOf(listOf("我", "你"), listOf("要"), listOf("去"))
        assertEquals("我要去", SentenceDecoder(trigram = trigram).decode(slots).first().text)
    }

    @Test
    fun committedPairFlipsANearTie() {
        // Without any LM and any cache every path ties, so the input order wins: 你要去.
        val slots = listOf(listOf("你", "我"), listOf("要"), listOf("去"))
        assertEquals("你要去", SentenceDecoder().decode(slots).first().text)
        val cache = CacheLm()
        cache.noteCommitted(listOf("我", "要", "去"))
        assertEquals("我要去", SentenceDecoder(cache = cache).decode(slots).first().text)
    }

    @Test
    fun emptyOrNullCacheKeepsTheOldScores() {
        val scores = MapScores(
            unigram = mapOf("行" to -3f, "型" to -3f, "吧" to -3f, "巴" to -3f),
            bigram = mapOf(("行" to "吧") to -0.5f),
        )
        val slots = listOf(listOf("行", "型"), listOf("吧", "巴"))
        val plain = SentenceDecoder(scores).decode(slots).first()
        val explicitlyNull = SentenceDecoder(scores, cache = null).decode(slots).first()
        val emptyCache = SentenceDecoder(scores, cache = CacheLm()).decode(slots).first()
        assertEquals(plain.text, explicitlyNull.text)
        assertEquals(plain.score, explicitlyNull.score, 0.0)
        assertEquals(plain.text, emptyCache.text)
        assertEquals(plain.score, emptyCache.score, 0.0)
    }

    @Test
    fun cacheWorksWhenTheTableIsNotLoaded() {
        // WordBigram.load() of a missing file yields an unloaded table; the cache must still help.
        val cache = CacheLm()
        cache.noteCommitted(listOf("我", "要", "去"))
        val slots = listOf(listOf("你", "我"), listOf("要"), listOf("去"))
        val decoded = SentenceDecoder(scores = null, cache = cache).decode(slots)
        assertEquals("我要去", decoded.first().text)
    }

    @Test
    fun cacheWorksWithAnUnloadedBigramInstance() {
        val cache = CacheLm()
        cache.noteCommitted(listOf("我", "要", "去"))
        val table = WordBigram.load(File("missing-word-bigram.bin"))
        try {
            assertTrue(!table.isLoaded)
            val slots = listOf(listOf("你", "我"), listOf("要"), listOf("去"))
            val decoded = SentenceDecoder(table, cache = cache).decode(slots)
            assertEquals("我要去", decoded.first().text)
        } finally {
            table.clear()
        }
    }

    @Test
    fun rerankerCanPromoteALowerNgramCandidate() {
        val table = MapScores(
            unigram = mapOf("星" to -1f, "行" to -3f, "爸" to -1f, "吧" to -1f),
            bigram = mapOf(("星" to "爸") to 0f, ("行" to "吧") to -0.1f),
        )
        val reranker = SentenceReranker { words ->
            if (words == listOf("行", "吧")) 0.0 else -10.0
        }
        val decoded = SentenceDecoder(table, reranker = reranker, rerankerWeight = 2.0).decode(
            listOf(listOf("星", "行"), listOf("爸", "吧")),
        )
        assertTrue(decoded.isNotEmpty())
        assertEquals("行吧", decoded.first().text)
    }

    @Test
    fun rerankerIsOnlyConsultedForTheHeadOfTheList() {
        var calls = 0
        val reranker = SentenceReranker {
            calls++
            0.0
        }
        val syllables = List(2) { digit -> List(4) { index -> "w${digit}_$index" } }
        val decoded = SentenceDecoder(
            MapScores(),
            beamSize = 16,
            candidatesPerSyllable = 4,
            reranker = reranker,
        ).decode(syllables)
        assertEquals(16, decoded.size)
        assertTrue("reranker calls=$calls", calls <= SentenceDecoder.RERANK_TOP_K)
    }
}
