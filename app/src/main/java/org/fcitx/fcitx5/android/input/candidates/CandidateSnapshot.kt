/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedPageState


/**
 * m02745: one item of the chips the strip has just rendered.
 *
 * The snapshot is deliberately dumb data: [text] is the raw chip text (no type prefix), [index]
 * is the native index the strip would hand back on a tap, [layer] is the ordering bucket and
 * [isEmoji] marks the chip that must stay at the tail of every surface.
 */
internal data class SnapshotItem(
    val text: String,
    val index: Int,
    val layer: Layer,
    val isEmoji: Boolean,
)

/**
 * m02745: the single description of the strip frame.
 *
 * Both the strip and the expanded window read this object, so the dropdown can never disagree
 * with the bar again (missing injected phrases, duplicated rows or a page label that counts words
 * the grid does not render).
 */
internal class CandidateSnapshot(
    val preedit: String,
    val remainder: String,
    val items: List<SnapshotItem>,
)

/** Pseudo index for rows that only exist inside the dropdown (engine continuation rows). */
internal const val SNAPSHOT_CONTINUATION_INDEX: Int = Int.MIN_VALUE

/**
 * m02745: build the snapshot item list for one strip frame.
 *
 * Duplicated texts keep their first occurrence (the strip is already deduplicated upstream); the
 * emoji flag comes from the layer so the tail rule does not depend on glyph inspection.
 */
internal fun buildSnapshotItems(
    texts: Array<String>,
    indices: IntArray,
    layerOf: (text: String, index: Int) -> Layer,
): List<SnapshotItem> {
    if (texts.isEmpty()) return emptyList()
    val out = ArrayList<SnapshotItem>(texts.size)
    val seen = HashSet<String>(texts.size * 2)
    for (i in texts.indices) {
        val text = texts[i]
        if (text.isBlank() || !seen.add(text)) continue
        val layer = layerOf(text, indices[i])
        out += SnapshotItem(
            text = text,
            index = indices[i],
            layer = layer,
            isEmoji = layer == Layer.EMOJI,
        )
    }
    return out
}

/**
 * m02745: the dropdown must be a superset of the strip.
 *
 * The first segment is exactly the snapshot (same order, injected phrases/contacts/clipboard
 * included); the engine continuation follows with already-shown texts removed; emoji chips are
 * moved behind both so every surface keeps the "emoji last" rule.
 */
internal object ExpandedSuperset {

    /** Engine continuation rows carry this index; taps are validated by text. */
    const val CONTINUATION_INDEX: Int = Int.MIN_VALUE

    /**
     * Same contract as [buildSnapshotItems], exposed as an object member: internal top-level
     * functions of the main source set are not visible to this project's unit tests.
     */
    fun build(
        texts: Array<String>,
        indices: IntArray,
        layerOf: (text: String, index: Int) -> Layer,
    ): List<SnapshotItem> = buildSnapshotItems(texts, indices, layerOf)

    fun merge(
        strip: List<SnapshotItem>,
        continuation: List<String>,
    ): List<SnapshotItem> {
        if (strip.isEmpty() && continuation.isEmpty()) return emptyList()
        val head = ArrayList<SnapshotItem>(strip.size + continuation.size)
        val tail = ArrayList<SnapshotItem>(2)
        val seen = HashSet<String>(strip.size + continuation.size)
        for (item in strip) {
            if (item.text.isBlank() || !seen.add(item.text)) continue
            if (item.isEmoji) tail += item else head += item
        }
        for (text in continuation) {
            if (text.isBlank() || !seen.add(text)) continue
            head += SnapshotItem(
                text = text,
                index = SNAPSHOT_CONTINUATION_INDEX,
                layer = Layer.PREFIX,
                isEmoji = isEmojiText(text),
            )
        }
        return head + tail
    }

    /** Denominator of the "1/N" label: the real number of rows the grid can render. */
    fun pageCount(itemCount: Int): Int = ExpandedPageState.pageCount(itemCount)

    /** Best-effort emoji test for engine rows that never went through the strip pipeline. */
    fun isEmojiText(text: String): Boolean {
        if (text.isEmpty()) return false
        var hasEmoji = false
        var i = 0
        while (i < text.length) {
            val code = Character.codePointAt(text, i)
            val inSymbolRange = code in 0x1F000..0x1FAFF || code in 0x2600..0x27BF
            if (!inSymbolRange) return false
            hasEmoji = true
            i += Character.charCount(code)
        }
        return hasEmoji
    }
}
