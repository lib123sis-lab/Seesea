/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

/**
 * R1: the candidate strip renders whatever a [CandidateSource] describes.
 *
 * Engine candidates, keyboard-local candidates and the merged view all speak this vocabulary, so
 * the view layer no longer knows where a chip came from — only that a negative native index means
 * "route the click back to the keyboard".
 */
internal interface CandidateSource {
    val texts: Array<String>

    /** Native engine index per text; negative values are keyboard-local (`-1 - localIndex`). */
    val nativeIndices: IntArray

    /** Number reported to the adapter so the expanded window knows whether more pages exist. */
    val total: Int
}

/**
 * Candidate list composition, independent of the strip's views.
 *
 * The keyboard can publish candidates that never went through the engine (nine-key
 * abbreviations). They are rendered first and identified by a negative native index
 * (`-1 - localIndex`), so a click can route back to the keyboard instead of the engine.
 *
 * Engine words that are textually identical to a local chip are dropped to avoid showing
 * the same word twice; the adapter [MergedCandidates.total] is reduced by the same amount so the
 * expanded page count cannot promise pages the strip will never render.
 */
internal data class MergedCandidates(
    override val texts: Array<String>,
    override val nativeIndices: IntArray,
    override val total: Int,
) : CandidateSource

internal object CandidateMerge {

    /**
     * @param local keyboard-provided candidates, highest priority, in publication order
     * @param engineTexts visible engine candidates of the current page
     * @param engineIndices native index of every entry in [engineTexts]
     * @param engineTotal engine's total candidate count
     */
    fun merge(
        local: List<String>,
        engineTexts: Array<String>,
        engineIndices: IntArray,
        engineTotal: Int,
    ): CandidateSource {
        require(engineTexts.size == engineIndices.size) {
            "engine texts/indices mismatch: ${engineTexts.size} != ${engineIndices.size}"
        }
        val localSet = local.toHashSet()
        val keptTexts = ArrayList<String>(engineTexts.size)
        val keptIndices = ArrayList<Int>(engineIndices.size)
        for (i in engineTexts.indices) {
            // Keep the local chip: it commits through LocalCandidateAction, which drops the
            // digit composition first, while the engine index would commit through the engine.
            if (engineTexts[i] in localSet) continue
            keptTexts += engineTexts[i]
            keptIndices += engineIndices[i]
        }
        val texts = local.toTypedArray() + keptTexts.toTypedArray()
        val nativeIndices = IntArray(local.size) { -1 - it } + keptIndices.toIntArray()
        val dropped = engineTexts.size - keptTexts.size
        val total = (engineTotal + local.size - dropped).coerceAtLeast(texts.size)
        return MergedCandidates(texts, nativeIndices, total)
    }
}
