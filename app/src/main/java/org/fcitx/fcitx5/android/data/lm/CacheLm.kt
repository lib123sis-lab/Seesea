/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import kotlin.math.log10

/**
 * Adaptive, session-local language-model cache.
 *
 * The shipping [WordBigram]/[WordTrigram] tables are frozen at build time, so a word pair the user
 * types every day starts at exactly the same score as one they have never typed. [CacheLm] keeps a
 * bounded, in-memory record of the words the user actually commits and gives a *small* additive
 * bonus to transitions it has seen, without touching the base tables:
 *
 * ```
 * cacheBonus(prev, word) = CACHE_WEIGHT * log10(1 + committedCount(prev, word))
 * ```
 *
 * The bonus is intentionally tiny (at most ~0.5 even after thousands of commits): it should break
 * near-ties in favour of the user's own habit, never overrule a solid bigram or trigram. With no
 * observations at all every method returns `0` and the decoder's score is byte-for-byte the old
 * one, so a fresh install behaves exactly like before this cache existed.
 *
 * Storage is two access-ordered LRUs — [DEFAULT_UNIGRAM_CAPACITY] distinct words and
 * [DEFAULT_BIGRAM_CAPACITY] distinct pairs — which bounds the whole structure to roughly 1–2 MB
 * regardless of how long the user types. Every lookup and insert is O(1) under one lock (the maps
 * are small, so contention between the input thread and a background commit is negligible).
 * Nothing here throws, so a broken caller cannot break keystrokes.
 *
 * Not included, deliberately: a neural (ONNX) rescoring model. That needs offline training plus an
 * `onnxruntime` dependency and is out of scope for the v0.5.8 LM work ("需要离线训练与
 * onnxruntime，暂不落") — the cache is the cheap adaptive step until then.
 */
class CacheLm(
    private val unigramCapacity: Int = DEFAULT_UNIGRAM_CAPACITY,
    private val bigramCapacity: Int = DEFAULT_BIGRAM_CAPACITY,
) {

    private val lock = Any()

    /** Word -> times committed; access-ordered so the oldest word is evicted first. */
    private val unigrams = object : LinkedHashMap<String, Int>(unigramCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean =
            size > unigramCapacity
    }

    /** `prev\u0000word` -> times committed together; the hot path of [bonus]. */
    private val bigrams = object : LinkedHashMap<String, Int>(bigramCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean =
            size > bigramCapacity
    }

    /** Last word of the previous commit, so a sentence boundary still counts as one transition. */
    private var lastCommittedWord: String? = null

    /** Distinct words currently remembered (bounded by [unigramCapacity]). */
    val unigramSize: Int get() = synchronized(lock) { unigrams.size }

    /** Distinct word pairs currently remembered (bounded by [bigramCapacity]). */
    val bigramSize: Int get() = synchronized(lock) { bigrams.size }

    /**
     * Records one committed sentence (or phrase) in order.
     *
     * Empty words are ignored; repeated pairs increment their counter up to [MAX_COUNT], so a very
     * chatty user cannot push the bonus past its small ceiling. The call is thread-safe and cheap
     * (one pass over the words).
     */
    fun noteCommitted(words: List<String>) {
        if (words.isEmpty()) return
        synchronized(lock) {
            var previous = lastCommittedWord
            for (raw in words) {
                val word = raw.trim()
                if (word.isEmpty()) continue
                val count = (unigrams[word] ?: 0) + 1
                unigrams[word] = count.coerceAtMost(MAX_COUNT)
                if (previous != null && previous != word) {
                    val key = pairKey(previous, word)
                    val pairCount = (bigrams[key] ?: 0) + 1
                    bigrams[key] = pairCount.coerceAtMost(MAX_COUNT)
                }
                previous = word
            }
            lastCommittedWord = previous
        }
    }

    /** [noteCommitted] for a single word, useful for one-shot commits from a candidate strip. */
    fun noteCommitted(word: String) = noteCommitted(listOf(word))

    /**
     * Additive bigram bonus for [prev] -> [word], in the same log10 units as the base tables.
     * `0.0` means "this pair was never committed in this session", which is the neutral backoff the
     * decoder expects; passing empty strings is also neutral.
     */
    fun bonus(prev: String, word: String): Double {
        if (prev.isEmpty() || word.isEmpty() || prev == word) return 0.0
        val count = synchronized(lock) { bigrams[pairKey(prev, word)] } ?: return 0.0
        return PAIR_WEIGHT * log10(1.0 + count)
    }

    /** Smaller per-word recency bonus, for the first word of a sentence where no pair exists yet. */
    fun unigramBonus(word: String): Double {
        if (word.isEmpty()) return 0.0
        val count = synchronized(lock) { unigrams[word] } ?: return 0.0
        return WORD_WEIGHT * log10(1.0 + count)
    }

    /** How many times [prev] -> [word] was committed (0 when evicted or never seen). */
    fun pairCount(prev: String, word: String): Int =
        synchronized(lock) { bigrams[pairKey(prev, word)] ?: 0 }

    /** How many times [word] was committed (0 when evicted or never seen). */
    fun wordCount(word: String): Int = synchronized(lock) { unigrams[word] ?: 0 }

    /** Drops every observation, e.g. when the user clears learning data. */
    fun clear() {
        synchronized(lock) {
            unigrams.clear()
            bigrams.clear()
            lastCommittedWord = null
        }
    }

    /**
     * Serialises the counters for on-disk persistence (`u<TAB>word<TAB>count`,
     * `b<TAB>prev<TAB>word<TAB>count`). The text is the user's own words, so the caller must keep
     * the file in app-private storage — [LmCache] does.
     */
    fun snapshot(): List<String> = synchronized(lock) {
        val out = ArrayList<String>(unigrams.size + bigrams.size)
        for ((word, count) in unigrams) out += "u\t$word\t$count"
        for ((key, count) in bigrams) {
            val separator = key.indexOf(SEPARATOR)
            if (separator <= 0) continue
            out += "b\t${key.substring(0, separator)}\t${key.substring(separator + 1)}\t$count"
        }
        out
    }

    /** Restores [snapshot] output; malformed lines are skipped and never throw. */
    fun restore(lines: List<String>) {
        synchronized(lock) {
            for (line in lines) {
                val parts = line.split('\t')
                when {
                    parts.size == 3 && parts[0] == "u" -> {
                        val count = parts[2].toIntOrNull() ?: continue
                        if (parts[1].isEmpty() || count <= 0) continue
                        unigrams[parts[1]] = count.coerceAtMost(MAX_COUNT)
                    }
                    parts.size == 4 && parts[0] == "b" -> {
                        val count = parts[3].toIntOrNull() ?: continue
                        if (parts[1].isEmpty() || parts[2].isEmpty() || count <= 0) continue
                        bigrams[pairKey(parts[1], parts[2])] = count.coerceAtMost(MAX_COUNT)
                    }
                }
            }
            lastCommittedWord = null
        }
    }

    private fun pairKey(prev: String, word: String): String = prev + SEPARATOR + word

    companion object {
        /** Weight of a committed pair; ≈0.5 at [MAX_COUNT]. */
        const val PAIR_WEIGHT = 0.15

        /** Weight of a committed single word; deliberately below [PAIR_WEIGHT]. */
        const val WORD_WEIGHT = 0.05

        /** Distinct words remembered before the LRU evicts the least recently used one. */
        const val DEFAULT_UNIGRAM_CAPACITY = 4096

        /** Distinct pairs remembered before the LRU evicts the least recently used one. */
        const val DEFAULT_BIGRAM_CAPACITY = 8192

        /** Counter ceiling: keeps the bonus bounded and the map values small. */
        const val MAX_COUNT = 4096

        private const val SEPARATOR = '\u0000'
    }
}
