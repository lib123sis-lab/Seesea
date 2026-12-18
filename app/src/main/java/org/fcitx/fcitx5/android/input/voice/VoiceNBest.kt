/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.lm.BigramModel
import org.fcitx.fcitx5.android.data.lm.BigramScorer
import org.fcitx.fcitx5.android.data.lm.ConfusionSets

import android.content.Context
import kotlin.math.pow

/**
 * Local n-best reranking for streaming ASR results.
 *
 * The packaged sherpa-onnx Java binding only exposes the single best transcript through
 * [com.k2fsa.sherpa.onnx.OnlineRecognizer.getResult]; there is no public n-best list. We therefore
 * build a small local candidate set around the recognizer output:
 *
 * 1. the recognizer text itself (with its per-token confidence),
 * 2. a phoneme-hotword rewrite ([AsrHotwords]),
 * 3. same-pinyin character variants from the bundled confusion tables ([ConfusionSets]).
 *
 * Every candidate is rescored with the shipped Chinese bigram model ([BigramScorer]) plus the ASR
 * confidence and hotword boost, and the best one wins. Ties keep the recognizer text, so the rerank
 * may alter the recognizer output; a higher language score is not acoustic evidence for a variant.
 *
 * The scoring core is Android-free so it is covered by JVM tests; [rerank] is the Android facade
 * that lazily loads the bigram model and hotword table once.
 */
internal object VoiceNBest {

    const val MAX_CANDIDATES = 5

    /** Weights of the three evidence sources; they sum to one. */
    private const val BIGRAM_WEIGHT = 0.5
    private const val CONFIDENCE_WEIGHT = 0.3
    private const val HOTWORD_WEIGHT = 0.2

    /** Candidates whose transcript is unchanged keep this fraction of the ASR confidence. */
    private const val CHANGED_CHAR_PENALTY = 0.95

    private const val UNKNOWN_CHAR_PENALTY = -2.0
    private const val MAX_CONFUSION_POSITIONS = 4
    private const val MAX_CONFUSION_VARIANTS = 2

    data class Candidate(
        val text: String,
        val score: Double,
        val source: String,
    )

    private data class Scored(
        val text: String,
        val base: String,
        val changed: Int,
        val source: String,
        val bigram: Double,
        val confidence: Double,
        val hotword: Double,
    )

    /**
     * Reranks [text] and returns the winning transcript. Never throws: missing tables simply
     * reduce the candidate set.
     */
    fun rerank(
        text: String,
        confidence: Float,
        scorer: BigramScorer?,
        hotwords: AsrHotwords?,
        confusions: ConfusionSets?,
    ): String = if (!VoiceAcousticConfidence.usable(confidence)) text else
        candidates(text, confidence, scorer, hotwords, confusions).firstOrNull()?.text ?: text

    /** All candidates, best first. The recognizer text is always first on ties. */
    fun candidates(
        text: String,
        confidence: Float,
        scorer: BigramScorer?,
        hotwords: AsrHotwords?,
        confusions: ConfusionSets?,
    ): List<Candidate> {
        val base = text.trim()
        if (base.isEmpty()) return emptyList()
        val scored = ArrayList<Scored>(MAX_CANDIDATES + 2)
        scored += scoreCandidate(base, base, 0, "asr", confidence, scorer, hotwords)

        val rewritten = hotwords?.rewrite(base) ?: base
        if (rewritten != base) {
            scored += scoreCandidate(
                rewritten, base, changedChars(base, rewritten), "hotword",
                confidence * 1.1f, scorer, hotwords,
            )
        }

        if (confusions != null) {
            var position = 0
            for (index in base.indices) {
                if (position >= MAX_CONFUSION_POSITIONS) break
                val alternatives = confusions.samePinyin(base[index])
                if (alternatives.isEmpty()) continue
                position++
                var variants = 0
                for (alternative in alternatives) {
                    if (variants >= MAX_CONFUSION_VARIANTS) break
                    if (alternative == base[index]) continue
                    val variant = base.substring(0, index) + alternative + base.substring(index + 1)
                    scored += scoreCandidate(
                        variant, base, 1, "pinyin",
                        confidence, scorer, hotwords,
                    )
                    variants++
                }
            }
        }

        val best = scored.sortedWith(
            compareByDescending<Scored> { it.finalScore() }
                .thenBy { if (it.text == base) 0 else 1 }
                .thenBy { it.text },
        )
        val seen = HashSet<String>(best.size)
        val out = ArrayList<Candidate>(MAX_CANDIDATES)
        for (item in best) {
            if (!seen.add(item.text)) continue
            out += Candidate(item.text, item.finalScore(), item.source)
            if (out.size >= MAX_CANDIDATES) break
        }
        return out
    }

    private fun Scored.finalScore(): Double =
        BIGRAM_WEIGHT * bigram + CONFIDENCE_WEIGHT * confidence + HOTWORD_WEIGHT * hotword

    private fun scoreCandidate(
        text: String,
        base: String,
        changed: Int,
        source: String,
        confidence: Float,
        scorer: BigramScorer?,
        hotwords: AsrHotwords?,
    ): Scored {
        val confidenceScore = (confidence.coerceIn(0f, 1f) *
            CHANGED_CHAR_PENALTY.pow(changed.toDouble()))
        val hotwordScore = ((hotwords?.boost(text) ?: 0f) / 2f)
            .coerceIn(-1f, 1f)
            .toDouble()
        return Scored(
            text = text,
            base = base,
            changed = changed,
            source = source,
            bigram = if (scorer == null) 0.0 else bigramScore(text, scorer),
            confidence = confidenceScore,
            hotword = hotwordScore,
        )
    }

    /**
     * Mean of the character unigram log-probabilities plus the mean normalized bigram transition.
     * Unknown characters are penalized instead of scoring zero so they cannot masquerade as good
     * transitions.
     */
    private fun bigramScore(text: String, scorer: BigramScorer): Double {
        if (text.isEmpty()) return 0.0
        var unigramSum = 0.0
        var bigramSum = 0.0
        var bigramCount = 0
        var previous = -1
        for (char in text) {
            if (char !in '\u4e00'..'\u9fff' && char !in '\u3400'..'\u4dbf') {
                previous = -1
                continue
            }
            val id = scorer.id(char.toString())
            if (id < 0) {
                unigramSum += UNKNOWN_CHAR_PENALTY
                previous = -1
                continue
            }
            unigramSum += scorer.unigram(id)
            if (previous >= 0) {
                bigramSum += scorer.normalizedBigram(previous, id)
                bigramCount++
            }
            previous = id
        }
        val unigramMean = unigramSum / text.length.coerceAtLeast(1)
        val bigramMean = if (bigramCount == 0) 0.0 else bigramSum / bigramCount
        return unigramMean + bigramMean
    }

    private fun changedChars(base: String, other: String): Int {
        val length = minOf(base.length, other.length)
        var changed = 0
        for (index in 0 until length) if (base[index] != other[index]) changed++
        return changed + kotlin.math.abs(base.length - other.length)
    }

    // ---------------------------------------------------------------------------------------------
    // Android facade: lazily open the bigram model / hotword table / confusion tables.

    private val bigramCache = java.util.concurrent.atomic.AtomicReference<BigramModel?>()
    private val hotwordCache = java.util.concurrent.atomic.AtomicReference<AsrHotwords?>()
    private val confusionCache = java.util.concurrent.atomic.AtomicReference<ConfusionSets?>()

    /**
     * Warms the bigram model, the hotword table and the confusion sets. Call from a background
     * thread (model preparation) so the first final result does not pay the load cost on the UI
     * thread.
     */
    fun prepare(context: Context) {
        bigram(context)
        hotwords(context)
        confusions(context)
    }

    /**
     * Rerank [text] using the models warmed by [prepare]. If they are not available (pack missing,
     * load failure) the recognizer text is returned unchanged, so dictation keeps working.
     */
    fun rerank(context: Context, text: String, confidence: Float): String {
        if (text.isBlank() || !VoiceAcousticConfidence.usable(confidence)) return text
        val scorer = bigramCache.get() ?: return text
        val hotwords = hotwordCache.get()
        val confusions = confusionCache.get()
        return rerank(text, confidence, scorer, hotwords, confusions)
    }

    fun release() {
        runCatching { bigramCache.getAndSet(null)?.close() }
        hotwordCache.set(null)
        confusionCache.set(null)
    }

    private fun bigram(context: Context): BigramModel? {
        bigramCache.get()?.let { return it }
        val opened = runCatching { BigramModel.open(context) }.getOrNull()
        if (opened != null) bigramCache.set(opened)
        return opened
    }

    private fun hotwords(context: Context): AsrHotwords? {
        hotwordCache.get()?.let { return it }
        val loaded = runCatching { AsrHotwords.load(context) }.getOrNull()
        if (loaded != null) hotwordCache.set(loaded)
        return loaded
    }

    private fun confusions(context: Context): ConfusionSets? {
        confusionCache.get()?.let { return it }
        val loaded = runCatching { ConfusionSets.loadBlocking(context) }.getOrNull()
        if (loaded != null) confusionCache.set(loaded)
        return loaded
    }
}
