// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/**
 * Turns per-character candidate groups (one group per [OverlaySegmentation] group) into whole
 * phrase candidates, e.g. `你` + `好` → `你好`.
 *
 * Stable beam search with a bounded context bonus. The confidence of an assembled
 * phrase is the weakest link, so a confident prefix can never hide an unsure suffix. Kept out of
 * [HandwritingWindow] so the merge rules are unit-testable on the JVM.
 */
internal object HandwritingOverlayAssembly {
    // Preserve the group's confidence distribution when replacing a common slot.
    fun withCommon(common: org.fcitx.fcitx5.android.input.handwriting.offline.CommonGlyphs?, items: List<Item>): List<Item> {
        if (common == null || items.isEmpty()) return items
        val ranked = items.sortedByDescending { it.confidence }
        return common.merge(ranked.map { it.text }).mapIndexed { index, text ->
            Item(text, ranked.getOrNull(index)?.confidence ?: ranked.last().confidence * .8)
        }
    }

    /** Candidates kept per group before the beam, bounding the product to 5^groups. */
    const val GROUP_CANDIDATES = 5

    /** Phrase candidates handed to the recognition reranker. */
    const val LIMIT = 10

    data class Item(val text: String, val confidence: Double)

    /**
     * @return up to [limit] phrases ordered by confidence, or an empty list when any group has no
     * usable candidate (a missing segment would otherwise produce a plausible but wrong phrase).
     */
    fun assemble(
        groups: List<List<Item>>, limit: Int = LIMIT,
        pairSupport: ((String, String) -> Double)? = null,
    ): List<Item> {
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
            // Evaluate each pair once per phrase. Only a near tie may be
            // influenced by context. Preserve the original ink confidence.
            beam = merged.entries.map { Item(it.key, it.value) to
                if (pairSupport == null || it.key.any { ch -> ch.code !in 0x4e00..0x9fff }) 0.0
                else (1 until it.key.length).sumOf { j ->
                    pairSupport(it.key[j-1].toString(), it.key[j].toString())
                        .takeIf { value -> value.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
                } / (it.key.length - 1).coerceAtLeast(1)
            }.sortedByDescending { (item, support) -> item.confidence + support * .025 }
                .map { it.first }
                .take(limit)
        }
        return beam.take(limit)
    }
}
