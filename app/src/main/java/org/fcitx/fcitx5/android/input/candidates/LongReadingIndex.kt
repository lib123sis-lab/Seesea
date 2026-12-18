// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/**
 * A long spelling should not require hundreds of synthetic strings per key.
 * Compare against attested readings of the same layout and an adjacent length.
 */
internal class LongReadingIndex {
    private val buckets = HashMap<Int, MutableList<String>>()

    private fun key(code: String) = code.length * 2 + if (code.first().isDigit()) 1 else 0

    fun add(code: String) {
        if (code.length in 24..41) buckets.getOrPut(key(code)) { ArrayList() }.add(code)
    }

    fun uniqueMatch(code: String, neighbors: Map<Char, String>): String? {
        var match: String? = null
        val bin = key(code)
        for (index in bin - 2..bin + 2 step 2) {
            for (reading in buckets[index] ?: continue) {
                if (!oneEdit(code, reading, neighbors)) continue
                if (match != null && match != reading) return null
                match = reading
            }
        }
        return match
    }

    private fun oneEdit(code: String, reading: String, neighbors: Map<Char, String>): Boolean {
        val end = minOf(code.length, reading.length)
        var at = 0
        while (at < end && code[at] == reading[at]) at++
        if (code.length > reading.length) {
            return at > 0 && code[at - 1] == code[at] && code.regionMatches(at + 1, reading, at, end - at)
        }
        if (code.length < reading.length) return code.regionMatches(at, reading, at + 1, end - at)
        if (at == end) return false
        if (at + 1 < end && code[at] == reading[at + 1] && code[at + 1] == reading[at]) {
            return code.regionMatches(at + 2, reading, at + 2, end - at - 2)
        }
        return reading[at] in neighbors[code[at]].orEmpty() &&
            code.regionMatches(at + 1, reading, at + 1, end - at - 1)
    }
}
