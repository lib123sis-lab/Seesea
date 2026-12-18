// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/**
 * Picks which language actually won when the same recording is decoded several ways.
 *
 * Every candidate decoder sees the whole utterance, so the scores have to be comparable without
 * knowing the model: a result is better when it produced more characters, when those characters are
 * mostly Chinese, and when the decoder did not fall back to an empty hypothesis.
 */
internal object MixedLanguageSelector {

    /**
     * @param confidence mean per-word confidence reported by the decoder, or 0 when the backend
     *   cannot report one. A decoder that heard the wrong language still forces words, so its mean
     *   confidence is the only backend-agnostic signal that separates hearing from guessing.
     */
    data class Hypothesis(val language: String, val text: String, val confidence: Double = 0.0)

    data class Scored(
        val language: String,
        val text: String,
        val score: Double,
        val confidence: Double = 0.0,
        val hanShare: Double = 0.0
    )

    private const val EMPTY_PENALTY = -1.0

    /**
     * Confidence added to the hypothesis the user asked for (Chinese on the Chinese dictation path).
     *
     * The English backend always forces words, so on Chinese speech it usually reports a nonzero
     * mean confidence even when it merely guessed. The Chinese model is the product's primary
     * language, so the preferred hypothesis gets a large bonus (scaled by how much Han text it
     * actually produced) — a clearly better English result still wins, but a close call no longer
     * trades Chinese for an English placeholder.
     */
    private const val PREFERRED_CONFIDENCE_BONUS = 0.35

    fun hanShare(text: String): Double {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0.0
        var han = 0
        var other = 0
        for (c in trimmed) {
            if (c in '\u4e00'..'\u9fff') han++ else if (!c.isWhitespace()) other++
        }
        val coverage = han + other
        return if (coverage == 0) 0.0 else han.toDouble() / coverage
    }

    fun score(text: String): Double {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return EMPTY_PENALTY
        return trimmed.length.toDouble() + hanShare(trimmed) * 4.0
    }

    private fun bonus(scored: Scored, prefer: String): Double =
        if (scored.language == prefer && scored.hanShare > 0.0) PREFERRED_CONFIDENCE_BONUS * scored.hanShare else 0.0

    fun pick(hypotheses: List<Hypothesis>, prefer: String = "cn"): Scored? {
        val scored = hypotheses.map {
            val text = it.text.trim()
            Scored(it.language, text, score(text), it.confidence, hanShare(text))
        }.filter { it.text.isNotEmpty() }
        if (scored.isEmpty()) return null
        val anyConfidence = scored.any { it.confidence > 0.0 }
        // Confidence first: it is comparable across models, while length only breaks near-ties.
        // The preferred language gets a small bonus so a forced English guess cannot outrank the
        // Chinese model when the dictation language is Chinese.
        return if (anyConfidence) scored.maxWithOrNull(
            compareBy<Scored> { it.confidence + bonus(it, prefer) }
                .thenBy { it.score }
                .thenBy { it.language == prefer }
        ) else scored.maxWithOrNull(
            compareBy<Scored> { it.score }.thenBy { it.language == prefer }
        )
    }
}
