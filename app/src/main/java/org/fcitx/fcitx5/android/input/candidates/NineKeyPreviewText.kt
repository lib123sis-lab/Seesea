/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * G77/G80: the one place that decides what the nine-key preview strip paints.
 *
 * The strip must show *the same split the candidates were built from*. Two other strings are
 * within reach at the call site and both are wrong here:
 *
 *  - the native engine preedit, which spells one letter per key (`s` for `shi` on 7). It is a
 *    shorthand representation, not a syllable directory, and painting it produced the reported
 *    `zheszhenkuaile`;
 *  - [NineKeySegmenter.segmentMixed], which intentionally emits single letters for syllables the
 *    table cannot cover (`s zhen kuai le`). That is a legitimate fallback for *candidates*, but
 *    read back as syllables it claims a syllable that does not exist.
 *
 * So the chooser takes the already-computed, frequency-ranked directory of the winning split
 * ([NineKeySegmenter.Segmentation.preedit]) and only accepts strings whose every segment is a
 * real (two letters or more) pinyin syllable. Anything else degrades to the honest compact
 * hint — the initials the user actually pressed — never to digits and never to fake syllables.
 *
 * This object is pure Kotlin (no Android types) so the whole decision is JVM-tested; the keyboard
 * merely feeds it the strings it already computed.
 */
internal object NineKeyPreviewText {
    // A long, unambiguous full spelling can also spell an incidental phrase (sheng / she mi).
    fun fullSyllable(digits: String, unique: String?, userChoice: Boolean): String? =
        unique?.takeIf { !userChoice && digits.length >= 4 && it.length == digits.length &&
            NineKeyCandidateRules.encodeDigits(it) == digits }


    /**
     * @param digits the raw nine-key digit run, used only to tell a single key press apart.
     * @param directory complete-syllable reading of the split the candidate came from, i.e.
     *   [NineKeySegmenter.Segmentation.preedit]. `null` when there is no such split (mixed run).
     * @param incompleteHint full-pinyin hint for a run the table cannot split (`ke bu ke y`).
     * @param singleKeyHint letter shown for a single key press (`m`, `s`, ...).
     * @param initials compact initials fallback (`zs`), already stripped of spaces.
     * @param firstCandidateReading complete dictionary reading when no split was explicitly picked.
     */
    fun choose(
        digits: String,
        directory: String?,
        incompleteHint: String?,
        singleKeyHint: String?,
        initials: String?,
        firstCandidateReading: String? = null,
    ): String? {
        if (digits.isEmpty()) return null
        // A single key has no syllable yet; the key's letter is the only honest preview.
        if (digits.length == 1) return clean(singleKeyHint) ?: clean(initials)
        // Beam search can prune a split that a real word still matches in the dictionary.
        exactSegmentation(digits, firstCandidateReading)?.let { return it.preedit }
        // Primary source: the winning split, but only when it really reads as syllables.
        clean(directory)?.let {
            if (isSyllableDirectory(it) || exactSegmentation(digits, it) != null) return it
        }
        // Partial pinyin (`ke bu ke y`) is still a readable prefix of what is being typed.
        clean(incompleteHint)?.let { if (isReadablePartial(it)) return it }
        // Last resort: compact initials. It cannot be misread as a syllable directory.
        return clean(initials)
    }

    /** Recovers an exact dictionary split even if the decoder's best paths did not include it. */
    fun exactSegmentation(digits: String, reading: String?): NineKeySegmenter.Segmentation? {
        val cleanReading = clean(reading) ?: return null
        val syllables = segments(cleanReading)
        val fullSyllables = syllables.all { it.length >= 2 || it == "a" || it == "o" || it == "e" }
        if (!fullSyllables || NineKeyCandidateRules.encodeDigits(cleanReading) != digits) return null
        return NineKeySegmenter.Segmentation(syllables, 0.0)
    }

    /** True when every space-separated segment is a full (>=2 letters) pinyin syllable. */
    fun isSyllableDirectory(text: String): Boolean {
        val segments = segments(text)
        return segments.isNotEmpty() && segments.all { it.length >= 2 }
    }

    /**
     * True when the hint reads as syllables plus at most one trailing partial syllable
     * (`ke bu ke y` while `yu` is still being typed). A single letter anywhere else means the
     * hint came from a shorthand split, not from a full-pinyin prefix.
     */
    fun isReadablePartial(text: String): Boolean {
        val segments = segments(text)
        if (segments.isEmpty()) return false
        if (segments.size == 1) return segments[0].length >= 2
        return segments.dropLast(1).all { it.length >= 2 }
    }

    private fun segments(text: String): List<String> =
        text.split(' ').filter { it.isNotEmpty() }

    private fun clean(text: String?): String? =
        text?.trim()?.takeIf { it.isNotEmpty() }
}
