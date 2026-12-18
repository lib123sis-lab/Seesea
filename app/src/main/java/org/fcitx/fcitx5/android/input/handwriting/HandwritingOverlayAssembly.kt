// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/**
 * Turns per-character candidate groups (one group per [OverlaySegmentation] group) into whole
 * phrase candidates, e.g. `你` + `好` → `你好`.
 *
 * Pure and order preserving: scoring is a beam over the groups, the confidence of an assembled
 * phrase is the weakest link, so a confident prefix can never hide an unsure suffix. Kept out of
 * [HandwritingWindow] so the merge rules are unit-testable on the JVM.
 */
internal object HandwritingOverlayAssembly {
    /** Candidates kept per group before the beam, bounding the product to 5^groups. */
    const val GROUP_CANDIDATES = 5

    /** Phrase candidates handed to the recognition reranker. */
    const val LIMIT = 10

    data class Item(val text: String, val confidence: Double)

    /**
     * @return up to [limit] phrases ordered by confidence, or an empty list when any group has no
     * usable candidate (a missing segment would otherwise produce a plausible but wrong phrase).
     */
    fun assemble(groups: List<List<Item>>, limit: Int = LIMIT): List<Item> {
        if (groups.isEmpty() || limit <= 0) return emptyList()
        val kept = groups.map { group ->
            group.filter { it.text.isNotEmpty() }
                .sortedByDescending { it.confidence }
                .distinctBy { it.text }
                .take(GROUP_CANDIDATES)
        }
        if (kept.any { it.isEmpty() }) return emptyList()
        var beam = kept.first().distinctBy { it.text }
        for (index in 1 until kept.size) {
            val merged = LinkedHashMap<String, Double>(beam.size * kept[index].size)
            for (prefix in beam) {
                for (suffix in kept[index]) {
                    val text = prefix.text + suffix.text
                    val confidence = minOf(prefix.confidence, suffix.confidence)
                    val previous = merged[text]
                    if (previous == null || confidence > previous) merged[text] = confidence
                }
            }
            beam = merged.entries
                .map { Item(it.key, it.value) }
                // If a weak suffix ties every phrase, retain the model's prefix order.
                // Alphabetical ordering here used to promote an unlikely first glyph.
                .sortedByDescending { it.confidence }
                .take(limit)
        }
        return beam.take(limit)
    }
}
