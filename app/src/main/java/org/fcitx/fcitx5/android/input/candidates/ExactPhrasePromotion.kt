package org.fcitx.fcitx5.android.input.candidates

/**
 * m03782: minimal, allocation-only promotion for an exact-code curated phrase.
 *
 * The 26-key strip appends the `common-phrases.tsv` chip after the engine candidates, so a user
 * who types `xingba` sees libime's 星爸 first even though 行吧 is the curated phrase for that exact
 * pinyin. This helper moves (or prepends) exactly one phrase chip to the front and leaves every
 * other candidate in its existing relative order. It never scores, sorts or looks up the engine
 * page — the earlier whole-table `smartReorder`/`CandidatePromotion` experiment was rolled back
 * because it ran a ranker over the full strip on every render.
 */
internal object ExactPhrasePromotion {

    /**
     * @param phrase the curated phrase whose pinyin equals the typed preedit, or null.
     * @param phraseIndex aux index used when the phrase chip has not been injected yet; it must be
     *   `<= -100_000` so [HorizontalCandidateComponent] commits it through the auxiliary channel.
     */
    fun promote(
        texts: Array<String>,
        indices: IntArray,
        phrase: String?,
        phraseIndex: Int = -101_000,
    ): Pair<Array<String>, IntArray> {
        if (phrase.isNullOrBlank() || texts.size != indices.size) return texts to indices
        val at = texts.indexOfFirst { it == phrase }
        if (at == 0) return texts to indices
        val outTexts = ArrayList<String>(texts.size + 1)
        val outIndices = ArrayList<Int>(texts.size + 1)
        outTexts.add(phrase)
        outIndices.add(if (at > 0) indices[at] else phraseIndex)
        for (i in texts.indices) {
            if (i == at) continue
            outTexts.add(texts[i])
            outIndices.add(indices[i])
        }
        return outTexts.toTypedArray() to outIndices.toIntArray()
    }
}
