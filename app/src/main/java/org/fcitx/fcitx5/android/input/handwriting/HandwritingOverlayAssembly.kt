// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.input.handwriting.offline.CommonGlyphs
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDecision.Candidate
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel

/**
 * Turns per-character candidate groups (one group per [OverlaySegmentation] group) into whole
 * phrase candidates, e.g. `你` + `好` → `你好`.
 *
 * Stable beam search with a bounded context bonus. The confidence of an assembled
 * phrase is the weakest link, so a confident prefix can never hide an unsure suffix. Kept out of
 * [HandwritingWindow] so the merge rules are unit-testable on the JVM.
 */
internal object HandwritingOverlayAssembly {
    fun group(result: NeuralModel.Fused): List<Item> {
        val image = result.image ?: return emptyList()
        val glyphs = singles(image.candidates, image.uncertainCandidates, image.suspectTrace)
        return withCommon(result.common, glyphs)
    }

    fun singles(accepted: List<Candidate>, uncertain: List<Candidate>, suspect: Boolean): List<Item> {
        fun extract(source: List<Candidate>) = source.mapNotNull {
            if (it.text.codePointCount(0, it.text.length) != 1) return@mapNotNull null
            val probability = it.ctcProbability ?: (1.0 / (1.0 + kotlin.math.exp(-it.score)))
            if (!probability.isFinite()) null else Item(it.text, probability.coerceIn(0.0, 1.0))
        }
        val primary = extract(accepted)
        return if (primary.isEmpty() && !suspect) extract(uncertain) else primary
    }

    // Preserve the group's confidence distribution when replacing a common slot.
    fun withCommon(common: CommonGlyphs?, items: List<Item>): List<Item> {
        if (common == null || items.isEmpty()) return items
        val ranked = items.sortedByDescending { it.confidence }
        return common.merge(ranked.map { it.text }).mapIndexed { index, text ->
            Item(text, ranked.getOrNull(index)?.confidence ?: ranked.last().confidence * .8)
        }
    }

    /** Candidates retained per character before combining with the previous beam. */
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
            group.filter { it.text.isNotEmpty() && it.confidence.isFinite() }
                .sortedByDescending { it.confidence }
                .distinctBy { it.text }
                .take(GROUP_CANDIDATES)
        }
        if (kept.any { it.isEmpty() }) return emptyList()
        // A weak suffix can tie very different prefixes on minimum confidence.
        // Only let context promote a phrase if EVERY glyph is close to its own leader.
        // Preserve the 0.90/0.80 contextual tie when both phrases share a weaker
        // suffix. A larger per-glyph deficit cannot be hidden by that suffix.
        val glyphTolerance = .10
        val bonus = .025
        data class Path(val item: Item, val near: Boolean, val support: Double)
        fun List<Item>.near(item: Item) = first().confidence <= item.confidence + glyphTolerance
        var beam = kept.first().map { Path(it, kept.first().near(it), 0.0) }
        val pairs = hashMapOf<Pair<Char, Char>, Double>()
        fun support(a: Char, b: Char): Double {
            if (pairSupport == null) return 0.0
            return pairs.getOrPut(a to b) {
                pairSupport(a.toString(), b.toString()).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
            }
        }
        for (index in 1 until kept.size) {
            val merged = LinkedHashMap<String, Path>()
            val group = kept[index]
            for (prefix in beam) {
                for (suffix in group) {
                    val text = prefix.item.text + suffix.text
                    val confidence = minOf(prefix.item.confidence, suffix.confidence)
                    val near = pairSupport != null && prefix.near && group.near(suffix) &&
                        text.all { it.code in 0x4e00..0x9fff }
                    // Only the newly joined boundary needs scoring. Each group is one glyph.
                    val sum = if (near) prefix.support + support(prefix.item.text.last(), suffix.text.first()) else 0.0
                    val old = merged[text]
                    if (old == null || confidence > old.item.confidence ||
                        (confidence == old.item.confidence && near && !old.near)) {
                        merged[text] = Path(Item(text, confidence), near, sum)
                    }
                }
            }
            beam = merged.values.sortedByDescending {
                it.item.confidence + bonus * it.support / (it.item.text.length - 1)
            }.take(limit)
        }
        return beam.take(limit).map { it.item }
    }
}
