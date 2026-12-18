/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

/**
 * Scoring surface the decoder needs. [WordBigram] implements it; tests pass a small map-backed
 * implementation so a decoding test never depends on the shipping asset.
 */
interface LmScores {

    /** log10 P(word); `0f` means "no information". */
    fun unigram(word: String): Float

    /** log10 P(word | prev); `0f` means "no information". */
    fun bigram(prev: String, word: String): Float

    companion object {
        /** Neutral scores: every candidate ties, so the decoder keeps the input order. */
        val NONE: LmScores = object : LmScores {
            override fun unigram(word: String): Float = 0f
            override fun bigram(prev: String, word: String): Float = 0f
        }
    }
}

/**
 * Optional third-order surface. [WordTrigram] implements it; tests pass a small map-backed stub.
 *
 * Legacy `trigram` returns zero for missing evidence. [observedScore] can distinguish an actual
 * quantised zero from a missing record; implementations without membership information stay neutral.
 */
interface TrigramScores {

    /** log10 P(word | first, second); `0f` means "no information". */
    fun trigram(first: String, second: String, word: String): Float

    /** Null is missing evidence. Implementations with exact membership may return a real 0f. */
    fun observedScore(first: String, second: String, word: String): Float? =
        trigram(first, second, word).takeIf { it != 0f }

    /** Whether the table knows the context `(first, second)` at all. */
    fun hasContext(first: String, second: String): Boolean

    companion object {
        /** Neutral scores: no trigram at all, so the decoder behaves exactly like the bigram-only path. */
        val NONE: TrigramScores = object : TrigramScores {
            override fun trigram(first: String, second: String, word: String): Float = 0f
            override fun hasContext(first: String, second: String): Boolean = false
        }
    }
}

/**
 * One beam-search result: the joined text, its score and the per-syllable words it chose.
 */
data class Decoded(
    val text: String,
    val score: Double,
    val perWord: List<String>,
)

/**
 * Optional neural reranker: average log10 P(word | prefix) over the candidate sentence.
 *
 * Returning `0.0` (or throwing) means "no evidence"; [SentenceDecoder] then keeps the n-gram score
 * unchanged, so a missing model never degrades the built-in ranking.
 */
fun interface SentenceReranker {
    fun score(words: List<String>): Double
}

/**
 * Beam-search decoder over syllable candidate lists: `行/星/型 …` + `吧/爸/八 …` becomes `行吧`.
 *
 * The decoder is deliberately pure Kotlin and allocation-frugal: each position expands the current
 * beam (at most [beamSize] states) with the candidates of one syllable (at most
 * [candidatesPerSyllable] words), so the working set is `beamSize * candidates` states regardless
 * of the sentence length; per state only one `Array<String?>` of the sentence length is copied.
 * There is no recursion, no regex and no IO — the caller owns the [LmScores]/[TrigramScores]
 * instances and the threads they touch.
 *
 * Scoring: `unigramWeight * sum unigram(word) + sum bigram(prev, word)
 * + sum boundedTrigramEvidence(prev2, prev, word) + sum cacheBonus(prev, word)
 * - lengthPenalty * (chars - words)` — an interpolated score for ranking, not a probability.
 * The [cache] term is a small additive bonus from [CacheLm] (words the user actually committed);
 * with `cache == null` — the default — it contributes exactly `0.0`, so scores are byte-for-byte
 * the old bigram/trigram ones. Unseen bigram transitions cost [UNSEEN_BIGRAM_PENALTY].
 * Trigram evidence uses [UNSEEN_TRIGRAM_PENALTY] as a reference floor, but remains neutral when absent.
 * The last term slightly prefers two-character words over cramming one long word into several
 * syllables, which is the usual failure mode of the per-syllable candidate lists.
 *
 * [trigram] is optional and defaults to `null`: without it the score is byte-for-byte the old
 * bigram-only score.
 *
 * Degradation: an empty input or a syllable without candidates yields an empty list — never an
 * exception and never a partial sentence. A score source that throws degrades to neutral scores.
 */
class SentenceDecoder(
    private val scores: LmScores? = null,
    private val beamSize: Int = DEFAULT_BEAM,
    private val candidatesPerSyllable: Int = DEFAULT_CANDIDATES,
    private val lengthPenalty: Double = DEFAULT_LENGTH_PENALTY,
    private val unigramWeight: Double = DEFAULT_UNIGRAM_WEIGHT,
    private val trigram: TrigramScores? = null,
    private val trigramWeight: Double = DEFAULT_TRIGRAM_WEIGHT,
    private val trigramPenalty: Double = UNSEEN_TRIGRAM_PENALTY,
    private val cache: CacheLm? = null,
    private val reranker: SentenceReranker? = null,
    private val rerankerWeight: Double = DEFAULT_RERANKER_WEIGHT,
) {

    /** Decode one candidate list per syllable; results are sorted best first, at most [beamSize]. */
    fun decode(syllables: List<List<String>>): List<Decoded> {
        if (syllables.isEmpty()) return emptyList()
        val slots = ArrayList<List<String>>(syllables.size)
        for (slot in syllables) {
            val cleaned = ArrayList<String>(minOf(slot.size, candidatesPerSyllable))
            for (word in slot) {
                if (word.isEmpty()) continue
                if (cleaned.contains(word)) continue
                cleaned += word
                if (cleaned.size >= candidatesPerSyllable) break
            }
            if (cleaned.isEmpty()) return emptyList()
            slots += cleaned
        }

        val size = slots.size
        var beam = ArrayList<State>(beamSize)
        beam += State(arrayOfNulls(size), 0.0, null)

        for (index in 0 until size) {
            val slot = slots[index]
            val next = ArrayList<State>(beam.size * slot.size)
            for (state in beam) {
                for (candidate in slot) {
                    val previous = state.last
                    var incremental = unigramWeight * unigramScore(candidate)
                    if (previous == null) {
                        // No pair exists yet: a small recency bonus breaks first-word ties.
                        incremental += cacheUnigramBonus(candidate)
                    } else {
                        incremental += bigramScore(previous, candidate)
                        if (index >= 2) {
                            incremental += trigramScore(state.words[index - 2], previous, candidate)
                        }
                        incremental += cacheBonus(previous, candidate)
                    }
                    val words = state.words.copyOf()
                    words[index] = candidate
                    next += State(words, state.score + incremental, candidate)
                }
            }
            if (next.isEmpty()) return emptyList()
            next.sortByDescending { it.score }
            beam = if (next.size > beamSize) ArrayList(next.subList(0, beamSize)) else next
        }

        val out = ArrayList<Decoded>(beam.size)
        for (state in beam) {
            val words = ArrayList<String>(size)
            var chars = 0
            for (index in 0 until size) {
                val word = state.words[index] ?: continue
                words += word
                chars += word.length
            }
            if (words.size != size) continue
            val penalty = lengthPenalty * (chars - size).coerceAtLeast(0)
            out += Decoded(words.joinToString(""), state.score - penalty, words)
        }
        // Stable: equal scores keep the candidate order supplied by the caller (never text order).
        out.sortByDescending { it.score }
        val boost = reranker ?: return out
        // Neural scoring is comparatively expensive: only re-rank the head of the n-gram list.
        val headSize = if (out.size > RERANK_TOP_K) RERANK_TOP_K else out.size
        // Score each head hypothesis exactly once: sortByDescending would call the selector on every
        // comparison, i.e. run the ONNX model O(n log n) times per keystroke.
        val scored = ArrayList<Pair<Decoded, Double>>(headSize)
        for (index in 0 until headSize) {
            val decoded = out[index]
            val neural = runCatching { boost.score(decoded.perWord) }.getOrNull() ?: 0.0
            scored += decoded to (decoded.score + rerankerWeight * neural * decoded.perWord.size)
        }
        scored.sortByDescending { it.second }
        val head = ArrayList<Decoded>(headSize)
        for (entry in scored) head += entry.first
        if (headSize == out.size) return head
        val merged = ArrayList<Decoded>(out.size)
        merged.addAll(head)
        for (index in headSize until out.size) merged += out[index]
        return merged
    }

    /**
     * Decode a digit run by asking [charSource] for the candidates of every two-digit syllable key.
     *
     * A nine-key syllable is usually two digits, so the tail is split into 2-digit groups; an odd
     * tail keeps its last digit alone. Engines that know their own syllable boundaries should pass
     * the explicit lists to [decode] instead.
     */
    fun decode(digits: String, charSource: (String) -> List<String>): List<Decoded> {
        val cleaned = digits.filter { it in '2'..'9' }
        if (cleaned.length < 2) return emptyList()
        val slots = ArrayList<List<String>>()
        var index = 0
        while (index < cleaned.length) {
            val width = if (cleaned.length - index == 1) 1 else 2
            val chunk = cleaned.substring(index, index + width)
            val candidates = runCatching { charSource(chunk) }.getOrDefault(emptyList())
            if (candidates.isEmpty()) return emptyList()
            slots += candidates
            index += width
        }
        return decode(slots)
    }

    private fun unigramScore(word: String): Double =
        runCatching { scores?.unigram(word)?.toDouble() ?: 0.0 }.getOrDefault(0.0)

    /**
     * Bigram contribution of one transition.
     *
     * The table reports unseen pairs as `0` (see [WordBigram]), which would make a *never seen* pair
     * score better than a rare but real one — `星爸` (unseen) would beat `行吧` (a curated, mildly
     * negative pair). Unseen transitions therefore get [UNSEEN_BIGRAM_PENALTY]. A score source that
     * throws stays neutral at `0` so a broken table cannot rewrite the order by itself.
     */
    private fun bigramScore(prev: String, word: String): Double {
        val raw = runCatching { scores?.bigram(prev, word)?.toDouble() }.getOrNull() ?: return 0.0
        return if (raw == 0.0) UNSEEN_BIGRAM_PENALTY else raw
    }

    /**
     * Trigram contribution of one three-word window.
     *
     * The unobserved baseline is neutral. Observed log probabilities are shifted relative to the
     * existing unseen-continuation floor and clipped to a bounded positive evidence bonus, so an
     * unknown context cannot outrank a supported transition merely because its score was zero.
     */
    private fun trigramScore(first: String?, second: String, word: String): Double {
        val table = trigram ?: return 0.0
        val previousPrevious = first ?: return 0.0
        val raw = runCatching { table.observedScore(previousPrevious, second, word)?.toDouble() }
            .getOrNull() ?: return 0.0
        if (!raw.isFinite() || !trigramPenalty.isFinite() || trigramPenalty >= 0.0) return 0.0
        return trigramWeight * (raw - trigramPenalty).coerceIn(0.0, -trigramPenalty)
    }

    /**
     * Adaptive bonus for a transition the user committed recently (see [CacheLm]).
     *
     * A missing cache, an evicted pair or a broken cache all read as `0.0` — "no extra evidence" —
     * which is exactly the pre-cache behaviour. The bonus never replaces the base score; it only
     * nudges near-ties toward the user's own habit.
     */
    private fun cacheBonus(prev: String, word: String): Double =
        runCatching { cache?.bonus(prev, word) ?: 0.0 }.getOrDefault(0.0)

    /** Smaller recency bonus for the first word of a sentence, where no pair exists yet. */
    private fun cacheUnigramBonus(word: String): Double =
        runCatching { cache?.unigramBonus(word) ?: 0.0 }.getOrDefault(0.0)

    /** One beam hypothesis: the chosen words plus the running score. */
    private class State(
        val words: Array<String?>,
        val score: Double,
        val last: String?,
    )

    companion object {
        const val DEFAULT_BEAM = 4
        const val DEFAULT_CANDIDATES = 16
        const val DEFAULT_LENGTH_PENALTY = 0.02

        /** Number of head hypotheses handed to the optional neural reranker. */
        const val RERANK_TOP_K = 4

        /** Score charged for a transition the table has never seen (formerly `0`, which rewarded it). */
        const val UNSEEN_BIGRAM_PENALTY = -3.0

        /**
         * Weight of the trigram term when a [TrigramScores] table is supplied. Kept below the
         * bigram's full weight because the 3-gram table is aggressively pruned (6 MB of an 40 MB
         * budget), so it should re-rank near-ties rather than overrule a solid bigram.
         */
        const val DEFAULT_TRIGRAM_WEIGHT = 0.5

        /** Reference floor for converting observed trigram log probabilities into bounded evidence. */
        const val UNSEEN_TRIGRAM_PENALTY = -2.0

        /**
         * Weight of the unigram term. Wikipedia prose over-represents topically frequent characters
         * (`尼`, `号`), so a full-strength unigram swamps the continuation evidence; 0.4 keeps `你好`
         * ahead of `尼号` while still letting common characters win ties.
         */
        const val DEFAULT_UNIGRAM_WEIGHT = 0.4

        /**
         * Weight of the optional neural reranker. The reranker reports an *average* log10
         * probability per word, so the decoder multiplies it by the sentence length to stay in the
         * same summed-log10 units as the n-gram score; 0.35 lets it reorder close candidates
         * without overruling a clear bigram/trigram preference.
         */
        const val DEFAULT_RERANKER_WEIGHT = 0.35
    }
}
