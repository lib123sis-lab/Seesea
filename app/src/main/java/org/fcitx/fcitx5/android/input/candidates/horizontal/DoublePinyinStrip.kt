// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CandidateNormalizer

/** Xiaohe, Ziranma and MS all use native decoding. MS also uses ';' as a final. */
internal object DoublePinyinStrip {
    fun remaining(text: String): String = text.takeLastWhile {
        it in 'a'..'z' || it in 'A'..'Z' || it == ';' || it == '\'' || it.isWhitespace()
    }.filterNot { it.isWhitespace() }.lowercase()

    fun nativeChoices(words: Array<String>, ids: IntArray, committed: String?): Pair<Array<String>, IntArray> {
        val (texts, indices) = CandidateNormalizer.dedupeIndexed(words, ids)
        if (committed == null || committed !in texts) return texts to indices
        val keep = texts.indices.filter { texts[it] != committed }
        return Array(keep.size) { texts[keep[it]] } to IntArray(keep.size) { indices[keep[it]] }
    }
}
