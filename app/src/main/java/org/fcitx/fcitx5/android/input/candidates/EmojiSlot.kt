package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.bar.CandidateEmoji

/** Prefer an exact semantic suggestion. Otherwise retain one laugh, thought or picker entry. */
internal object EmojiSlot {

    /** Laughing faces, in the order the user listed them. */
    private val LAUGH = listOf("😁", "😂", "🤣", "😊")

    /** 思考表情：sk/sikao（九键 75）时与笑类同规则占第 2 槽。 */
    private val THOUGHT = listOf("🤔")

    private fun pinnable(text: String): Boolean = text in LAUGH || text in THOUGHT

    /** Slot index the pinned face occupies (0-based; the "second candidate" is slot 1). */
    private const val LAUGH_SLOT = 1

    fun pin(texts: Array<String>, indices: IntArray, promote: Boolean = true, semantic: String? = null): Pair<Array<String>, IntArray> {
        if (texts.isEmpty() || texts.size != indices.size) return texts to indices
        var laughAt = -1
        var thoughtAt = -1
        var entryAt = -1
        var semanticAt = -1
        for (i in texts.indices) {
            val text = texts[i]
            if (indices[i] == CandidateEmoji.ENTRY_INDEX) {
                if (entryAt < 0) entryAt = i
            } else if (semanticAt < 0 && text == semantic) {
                semanticAt = i
            } else if (laughAt < 0 && text in LAUGH) {
                laughAt = i
            } else if (thoughtAt < 0 && text in THOUGHT) {
                thoughtAt = i
            }
        }
        // 笑类优先：同一串里同时有笑声与 🤔 时（罕见）第 2 槽留给笑类。
        val pinnedAt = if (semanticAt >= 0) semanticAt else if (laughAt >= 0) laughAt else thoughtAt
        if (pinnedAt < 0 && entryAt < 0 && texts.none { ExpandedSuperset.isEmojiText(it) }) return texts to indices
        val outTexts = ArrayList<String>(texts.size)
        val outIndices = ArrayList<Int>(indices.size)
        val seen = HashSet<String>(texts.size)
        for (i in texts.indices) {
            if (i == pinnedAt || i == entryAt) continue
            val text = texts[i]
            // A laugh/thinking face that is not the one we pin is still an emoji; drop it.
            if (pinnable(text) || ExpandedSuperset.isEmojiText(text)) continue
            if (!seen.add(text)) continue
            outTexts.add(text)
            outIndices.add(indices[i])
        }
        if (pinnedAt >= 0) {
            val pinnedText = texts[pinnedAt]
            val position = if (promote) minOf(LAUGH_SLOT, outTexts.size) else outTexts.size
            outTexts.add(position, pinnedText)
            outIndices.add(position, indices[pinnedAt])
            seen.add(pinnedText)
        }
        if (entryAt >= 0 && pinnedAt < 0) {
            val entryText = texts[entryAt]
            if (seen.add(entryText)) {
                outTexts.add(entryText)
                outIndices.add(indices[entryAt])
            }
        }
        return outTexts.toTypedArray() to outIndices.toIntArray()
    }
}
