// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Extra spellings for expanded nine-key results. Never nominate a default commit. */
internal object NumericOverflow {
    fun diagonal(key: Char): String = when (key) {
        '2' -> "46"
        '3' -> "5"
        '4' -> "28"
        '5' -> "37"
        '6' -> "28"
        '7' -> "5"
        '8' -> "46"
        '9' -> "5"
        else -> ""
    }

    inline fun collect(code: String, mixed: List<String>, visible: List<String>,
                       neighbors: Map<Char, String>, lookup: (String, (String) -> Unit) -> Unit): List<String> {
        val tail = ArrayList<String>(mixed.size + 8).apply { addAll(mixed) }
        val emit: (String) -> Unit = { word ->
            if (tail.size < 16 && word !in visible && word !in tail) tail.add(word)
        }
        for (i in 1..code.lastIndex) {
            if (code[i] == code[i - 1]) lookup(code.removeRange(i, i + 1), emit)
        }
        val probe = code.toCharArray()
        for (i in code.indices) {
            if (tail.size >= 12) break
            for (key in neighbors[code[i]].orEmpty() + diagonal(code[i])) {
                probe[i] = key
                lookup(probe.concatToString(), emit)
            }
            probe[i] = code[i]
        }
        // QWERTY corrections can project to distant digit keys. Check only
        // when there is space after actual keypad neighbours.
        for (i in code.indices) {
            if (tail.size >= 12) break
            for (key in '2'..'9') {
                if (key == code[i] || key in neighbors[code[i]].orEmpty() || key in diagonal(code[i])) continue
                probe[i] = key
                lookup(probe.concatToString(), emit)
            }
            probe[i] = code[i]
        }
        // One omitted digit in a longer run can still leave another valid word.
        if (code.length >= 7) for (i in code.indices) {
            if (tail.size >= 16) break
            val prefix = code.take(i)
            val suffix = code.drop(i)
            for (key in '2'..'9') if (i == 0 || code[i - 1] != key) lookup(prefix + key + suffix, emit)
        }
        return tail
    }
}
