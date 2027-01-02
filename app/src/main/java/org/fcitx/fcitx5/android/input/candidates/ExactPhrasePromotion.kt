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
    /** A slipped A→S in 那 + pronoun. The caller checks the correction preference and competing readings. */
    fun neighborParticle(code: String): String? = when (code) {
        "nsni" -> "那你"
        "nswo" -> "那我"
        "nsta" -> "那他"
        else -> null
    }

    fun placeAlternative(
        texts: Array<String>, indices: IntArray, word: String,
        protected: (String, Int) -> Boolean = { _, _ -> false }
    ): Pair<Array<String>, IntArray> {
        if (texts.isEmpty() || texts.size != indices.size) return texts to indices
        // Prefer a complete alternative to the leader's repeated one-character prefix.
        // Leave the leader and any personal, auxiliary or unrelated second choice in place.
        val prefix = texts.getOrNull(1)
        val slot = if (prefix != null && prefix.length == 1 && indices[1] >= 0 &&
            texts.first().length > 1 && texts.first().startsWith(prefix) && word.length > 1 &&
            !protected(prefix, indices[1])) 1 else minOf(2, texts.size)
        if ((0..minOf(slot, texts.lastIndex)).any { texts[it] == word }) return texts to indices
        val tail = promote(texts.copyOfRange(slot, texts.size), indices.copyOfRange(slot, indices.size), word, -101_099)
        return (texts.copyOfRange(0, slot) + tail.first) to (indices.copyOfRange(0, slot) + tail.second)
    }

    // A native three-character guess can split as 白 + 粗暴 even when the engine
    // also supplies 白醋 and the compact dictionary confirms 白醋包 for all syllables.
    fun preferCompound(head: String, phrase: String, words: Array<String>,
                       exact: Collection<String>, known: (String) -> Boolean): Boolean {
        if (phrase.length != 3 || head.length != 3 || head[0] != phrase[0] ||
            phrase !in exact || head in exact || !head.all { it in '㐀'..'鿿' }) return false
        val prefix = phrase.take(2)
        return (1 until minOf(24, words.size)).any { words[it] == prefix } && !known(head)
    }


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
