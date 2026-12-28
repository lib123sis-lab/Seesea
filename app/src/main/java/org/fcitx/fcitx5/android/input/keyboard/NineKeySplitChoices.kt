// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter.Segmentation

/** Keep the DP indices used for taps separate from the recall and side-column orders. */
internal object NineKeySplitChoices {
    private const val FULL_COLUMN_LIMIT = 8

    class Recall(source: List<Segmentation>, selectedIndex: Int, restored: Segmentation?) {
        val picked = restored?.takeIf { it in source }
        private val ordered = NineKeySegmenter.preferAbbreviations(selectedFirst(source, selectedIndex))
        val splits = if (picked == null) ordered else listOf(picked) + ordered.filterNot { it == picked }
        val fallback = ordered.firstOrNull()

        private fun selectedFirst(source: List<Segmentation>, index: Int): List<Segmentation> {
            if (index <= 0 || source.size <= 1) return source
            val selected = index.coerceAtMost(source.lastIndex)
            return buildList(source.size) {
                add(source[selected])
                source.forEachIndexed { i, split -> if (i != selected) add(split) }
            }
        }
    }

    class Column(
        private val source: List<Segmentation>,
        private val active: Segmentation?,
        private val firstSyllable: String?,
    ) {
        private fun choices(): List<Segmentation> {
            val order = NineKeySegmenter.preferAbbreviations(source)
            // The narrow column can distinguish only the first two syllables.
            val distinct = NineKeySegmenter.distinctForDisplay(
                if (active == null) order else listOf(active) + order
            )
            // After an explicit choice, keep alternative readings available for reselection.
            if (active != null || firstSyllable.isNullOrBlank()) return distinct
            return distinct.filter { it.syllables.firstOrNull() == firstSyllable }.ifEmpty { distinct }
        }

        fun rows(
            digitCount: Int,
            selected: Segmentation?,
            count: (String) -> Int,
            locked: (String) -> Boolean,
        ): List<NineKeySideSegmentation> {
            val choices = choices()
            // Long runs display a single row. Avoid querying the other rows during rapid typing.
            val visible = if (digitCount > FULL_COLUMN_LIMIT) choices.take(1) else choices
            val rows = visible.map { split ->
                val initials = split.initials
                NineKeySideSegmentation(
                    text = split.preedit,
                    rawIndex = source.indexOf(split),
                    initials = initials,
                    candidateCount = count(initials),
                    locked = locked(initials),
                )
            }
            if (rows.size < 2) return rows
            // Resolve each count once and keep the original order for ties.
            val selectedIndex = source.indexOf(selected)
            return rows.sortedWith(
                compareByDescending<NineKeySideSegmentation> { it.rawIndex == selectedIndex }
                    .thenByDescending { it.candidateCount }
                    .thenBy { it.syllables }
            )
        }
    }
}
