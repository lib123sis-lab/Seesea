/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

/**
 * Minimal view of the bundled bigram model, so that the corrector itself stays Android free and
 * unit tests can plug in hand written tables.
 */
internal interface BigramScorer {
    fun id(word: String): Int
    fun unigram(id: Int): Float

    /**
     * `logP(next | prev)` shifted so that an unseen pair scores `0`. The corrector only uses this
     * relative value, so the absolute floor does not leak into the weighting.
     */
    fun normalizedBigram(prev: Int, next: Int): Float
}
