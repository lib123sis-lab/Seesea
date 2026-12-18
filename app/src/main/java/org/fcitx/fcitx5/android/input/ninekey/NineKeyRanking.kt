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

/**
 * S3: context re-ranking on top of the existing nine-key candidate order.
 *
 * The core ranking (`candidates.NineKeyRanking`) answers "how well does this word match the typed
 * digits" and is intentionally left untouched. This layer answers a second question: "given the
 * word that was just committed and the sentence context, which of these look-alike candidates is
 * the one the user wants next". It is a pure function over an already ranked list so it can be
 * disabled or unit tested without touching the keyboard.
 *
 * Signals, each independently switchable:
 *  * **prediction** - the libime `zh_CN.lm.predict` list for the previous word; an exact hit at
 *    rank 0 is worth the full [Options.predictionWeight] and decays by 15 % per rank.
 *  * **bigram** - posterior of `previousWord -> candidate` from `zh-bigram.bin`, used linearly.
 *  * **usage** - learned per-word weight in 0..1 (`usage.tsv`, 30 day half-life). It is applied
 *    here exactly once; callers must not also pre-multiply it in `UserCandidateRanker`.
 *  * **polyphone** - for a single-character candidate whose character has two readings on the
 *    same digits, reward it when the prediction list starts with that character and penalize it
 *    when the context gives no support. Words with more than one character are left alone: their
 *    reading cannot be reconstructed from the digit string without the syllable table.
 *
 * Score formula: `final = base * (1 + sum(boost))`. Boosts are fractions of the base score, so a
 * context hit can never make a nearly-unrelated word jump over a much better digit match.
 */
internal object NineKeyRanking {
    const val VERSION: Int = 1

    /** How strongly each signal moves a candidate; all values are fractions of the base score. */
    data class Options(
        val predictionWeight: Double = 0.18,
        val bigramWeight: Double = 0.10,
        val usageWeight: Double = 0.30,
        val polyphoneWeight: Double = 0.05,
        val usePrediction: Boolean = true,
        val useBigram: Boolean = true,
        val useUsage: Boolean = true,
        val usePolyphone: Boolean = true
    ) {
        companion object {
            /** Every signal off - the layer is a no-op and returns the input order. */
            val OFF = Options(
                usePrediction = false,
                useBigram = false,
                useUsage = false,
                usePolyphone = false
            )
        }
    }

    /** All context inputs. Defaults describe an empty context. */
    data class Signals(
        val previousWord: String? = null,
        val predictions: List<String> = emptyList(),
        val bigram: NineKeyBigramScorer = NineKeyBigramScorer.NONE,
        val usage: NineKeyUsageProvider = NineKeyUsageProvider.NONE,
        val polyphone: NineKeyPolyphoneIndex = NineKeyPolyphoneIndex.EMPTY,
        val keyOfSyllable: (String) -> String? = { null }
    ) {
        companion object {
            val EMPTY = Signals()
        }
    }

    /** Learned usage weight, normally backed by `files/user-ranking/usage.tsv`. */
    fun interface NineKeyUsageProvider {
        /** 0..1 (0.6 is the documented single-event cap). */
        fun usage(word: String): Double

        companion object {
            val NONE = NineKeyUsageProvider { 0.0 }
        }
    }

    data class Result(
        val word: String,
        val code: String,
        val source: String,
        val baseScore: Double,
        val finalScore: Double,
        val boost: Double,
        val reasons: List<String>
    )

    /**
     * Re-ranks [ranked] using [signals].
     *
     * The sort is stable: equal final scores keep the core ranking order, which matters because
     * the core order already encodes frequency and source (EXACT before PREFIX before ABBREV).
     */
    fun rerank(
        ranked: List<CoreRanking.Ranked>,
        signals: Signals = Signals.EMPTY,
        options: Options = Options()
    ): List<Result> {
        if (ranked.isEmpty()) return emptyList()
        val predictionRanks = HashMap<String, Int>(signals.predictions.size)
        for ((index, word) in signals.predictions.withIndex()) {
            predictionRanks.putIfAbsent(word, index)
        }
        val previous = signals.previousWord?.takeIf { it.isNotBlank() }
        val results = ArrayList<Result>(ranked.size)
        for ((order, candidate) in ranked.withIndex()) {
            val base = candidate.score
            var boost = 0.0
            val reasons = ArrayList<String>(2)

            if (options.usePrediction && previous != null) {
                val rank = predictionRanks[candidate.word]
                if (rank != null) {
                    val decay = (1.0 - 0.15 * rank).coerceAtLeast(0.4)
                    boost += options.predictionWeight * decay
                    reasons += "predict#$rank"
                }
            }

            if (options.useBigram && previous != null) {
                val probability = signals.bigram.normalizedBigram(previous, candidate.word)
                if (probability > 0f) {
                    boost += options.bigramWeight * probability.toDouble()
                    reasons += "bigram=${"%.3f".format(probability)}"
                }
            }

            if (options.useUsage) {
                val usage = signals.usage.usage(candidate.word)
                if (usage > 0.0) {
                    val capped = usage.coerceIn(0.0, 1.0)
                    boost += options.usageWeight * capped
                    reasons += "usage=${"%.2f".format(capped)}"
                }
            }

            if (options.usePolyphone && candidate.word.length == 1) {
                val char = candidate.word[0]
                if (signals.polyphone.isPolyphonic(char)) {
                    val matching = signals.polyphone.readingsForCode(char, candidate.code, signals.keyOfSyllable)
                    if (matching.size > 1) {
                        val supported = signals.predictions.any { it.startsWith(char) }
                        if (supported) {
                            boost += options.polyphoneWeight
                            reasons += "polyphone-ok"
                        } else {
                            boost -= options.polyphoneWeight * 0.5
                            reasons += "polyphone-ambiguous"
                        }
                    }
                }
            }

            results += Result(
                word = candidate.word,
                code = candidate.code,
                source = candidate.source.name,
                baseScore = base,
                finalScore = base * (1.0 + boost),
                boost = boost,
                reasons = reasons
            )
        }
        // Stable sort: compare final score only, then fall back to the input index.
        return results
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Result>> { it.value.finalScore }
                    .thenBy { it.index }
            )
            .map { it.value }
    }
}
