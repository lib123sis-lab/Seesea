// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Only reorder live, already filtered native choices for this composition. */
internal class SegmentContinuation {
    private var spelling = ""
    private var anchor = ""
    private var selected = ""

    fun clear() {
        spelling = ""
        anchor = ""
        selected = ""
    }

    fun update(code: String, prefix: String, head: String?) {
        if (code.isEmpty() || !code.all { it in 'a'..'z' }) return clear()
        if (prefix.isEmpty()) {
            spelling = code
            anchor = head?.takeIf { it.length > 1 && it.all { c -> c in '㐀'..'鿿' } }.orEmpty()
            selected = ""
        } else if (selected != prefix || spelling != code) {
            if (!prefix.startsWith(selected) || !anchor.startsWith(prefix) || prefix.length >= anchor.length ||
                code.length >= spelling.length || !spelling.endsWith(code)
            ) return clear()
            selected = prefix
            spelling = code
        }
    }

    /** An exact dictionary split must account for every original letter. */
    fun missingOnset(prefix: String, rest: String, lookup: (String, String) -> String?): String? {
        if (prefix.length !in 1 until anchor.length || !anchor.startsWith(prefix) ||
            !prefix.startsWith(selected) || prefix == selected || rest.isEmpty() ||
            !spelling.endsWith(rest)) return null
        val remaining = anchor.drop(selected.length)
        val parts = lookup(remaining, spelling)?.split(' ') ?: return null
        if (parts.size != remaining.length || parts.any { it.isEmpty() } ||
            parts.joinToString("") != spelling) return null
        val consumed = prefix.length - selected.length
        val expected = parts.drop(consumed).joinToString("")
        if (!expected.endsWith(rest) || expected == rest ||
            expected.length - rest.length >= parts[consumed].length) return null
        val onset = expected.dropLast(rest.length)
        return expected.takeIf { onset == "zh" || onset == "ch" || onset == "sh" ||
            (onset.length == 1 && onset[0] in "bpmfdtnlgkhjqxrzcswy") }
    }

    fun remaining(code: String): String? =
        if (selected.isNotEmpty() && spelling == code) anchor.substring(selected.length) else null

    fun match(code: String, texts: Array<String>, ids: IntArray): Int {
        if (selected.isEmpty() || code != spelling || texts.size != ids.size) return -1
        val suffix = anchor.substring(selected.length)
        return texts.indices.firstOrNull { ids[it] >= 0 && texts[it] == suffix } ?: -1
    }
}
