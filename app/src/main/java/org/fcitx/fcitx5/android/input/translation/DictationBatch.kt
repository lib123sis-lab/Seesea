// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.fcitx.fcitx5.android.data.translation.HyDocument

/** A short dictation paragraph can share one prompt on each leg. Leave literal
 * spans, personal terms and partial sentences with the per-segment translator. */
internal object DictationBatch {
    private val ends = Regex("[。！？!?]|[.](?=\\s|$)")

    private fun boundaries(text: String) = ends.findAll(text).map {
        when (it.value) {
            "。", "." -> '.'
            "！", "!" -> '!'
            else -> '?'
        }
    }.toList()

    fun eligible(text: String, parts: List<HyDocument.Part>, toEnglish: Boolean): Boolean {
        if (text.length !in 4..160 || parts.size !in 2..7 || text.first().isWhitespace() ||
            text.last().isWhitespace()) return false
        var sentences = 0
        for (part in parts) {
            if (part.literal) {
                // A single gap between English sentences is represented as a literal.
                if (toEnglish || part.text != " ") return false
                continue
            }
            if (part.json || part.text.last() !in "。！？.!?" || boundaries(part.text).size != 1) return false
            if (toEnglish && part.text.any { it.isLetter() && it !in '一'..'鿿' }) return false
            if (!toEnglish && part.text.any { it.isLetter() && it !in 'A'..'Z' && it !in 'a'..'z' }) return false
            sentences++
        }
        return sentences in 2..4
    }

    data class Group(val text: String, val end: Int, val wholeUtterance: Boolean = false)

    fun dictation(parts: List<HyDocument.Part>, toEnglish: Boolean, original: String, text: String): Map<Int, Group> {
        if (parts.size in 2..16 && parts.none { it.json } &&
            DictationContext.canGroup(original, text, toEnglish)) {
            return mapOf(0 to Group(text, parts.size, wholeUtterance = true))
        }
        return plan(parts, toEnglish)
    }

    /** Plan disjoint groups, so a rejected result falls back to its original segments
     * once. Never merge the tail of a path, number or unfinished sentence. */
    fun plan(parts: List<HyDocument.Part>, toEnglish: Boolean): Map<Int, Group> {
        val groups = linkedMapOf<Int, Group>()
        var i = 0
        while (i < parts.lastIndex) {
            val start = i++
            if (parts[start].literal || parts[start].json) continue
            var previous = start - 1
            if (previous >= 0 && parts[previous].text == " ") previous--
            if (previous >= 0 && parts[previous].text.last() !in "。！？.!?\n") continue
            val text = StringBuilder()
            var candidate: Group? = null
            for (j in start until minOf(start + 7, parts.size)) {
                val part = parts[j]
                if (part.json || text.length + part.text.length > 160) break
                if (part.literal && (toEnglish || part.text != " ")) break
                text.append(part.text)
                if (j == start || part.literal) continue
                val joined = text.toString()
                if (!eligible(joined, parts.subList(start, j + 1), toEnglish)) break
                candidate = Group(joined, j + 1)
            }
            if (candidate != null) {
                groups[start] = candidate
                i = candidate.end
            }
        }
        return groups
    }

    /** A dropped sentence or a question turned into a statement must be retranslated
     * separately. Do not publish an unvalidated batch as a streaming preview. */
    fun complete(source: String, translated: String): Boolean =
        translated.lastOrNull()?.let { it in "。！？.!?" } == true &&
            boundaries(source) == boundaries(translated)
}
