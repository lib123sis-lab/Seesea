// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.sentence

/** Compare only sequences with matching token boundaries and full vocabulary coverage. */
internal object SentenceBackupOrder {
    fun scores(pool: List<String>, token: (String) -> Boolean,
               score: (List<String>) -> Double?): Map<String, Double> {
        val groups = linkedMapOf<List<Int>, MutableMap<String, List<String>>>()
        for (text in pool.take(12)) {
            if (text.length !in 4..16 || text.any { it !in '㐀'..'鿿' }) continue
            val parts = ArrayList<String>()
            var start = 0
            while (start < text.length) {
                val part = (minOf(4, text.length - start) downTo 1).firstNotNullOfOrNull { width ->
                    text.substring(start, start + width).takeIf(token)
                } ?: break
                parts.add(part)
                start += part.length
            }
            if (start != text.length || parts.size < 2) continue
            groups.getOrPut(parts.map { it.length }) { linkedMapOf() }[text] = parts
        }
        val group = groups.values.firstOrNull { it.size >= 2 } ?: return emptyMap()
        val scores = linkedMapOf<String, Double>()
        for ((word, tokens) in group.entries.take(3)) {
            val value = score(tokens) ?: return emptyMap()
            if (!value.isFinite() || value >= 0.0) return emptyMap()
            scores[word] = value
        }
        return scores
    }

    // Require roughly twice the geometric mean probability to swap eligible tickets.
    fun order(words: List<String>, scores: Map<String, Double>, eligible: (Int) -> Boolean): IntArray? {
        if (scores.size < 2) return null
        val slots = words.indices.filter { words[it] in scores && eligible(it) }
        if (slots.size < 2) return null
        val ids = IntArray(words.size) { it }
        var changed = false
        for (i in 1..slots.lastIndex) {
            for (k in i downTo 1) {
                val left = slots[k - 1]
                val right = slots[k]
                if (scores.getValue(words[ids[right]]) - scores.getValue(words[ids[left]]) < 0.30) break
                val tmp = ids[left]
                ids[left] = ids[right]
                ids[right] = tmp
                changed = true
            }
        }
        return ids.takeIf { changed }
    }
}
