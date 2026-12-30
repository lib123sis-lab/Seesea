// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

/** Only the umlaut omitted in standard spelling, never n/l + ü. */
internal fun canonicalPinyin(code: String): String {
    if ('v' !in code) return code
    return buildString(code.length) {
        for ((i, c) in code.withIndex())
            append(if (c == 'v' && i > 0 && code[i - 1] in "jqxy") 'u' else c)
    }
}

/** Full, initial and mixed pinyin lookup. No per-key dictionary IO. */
internal class MixedReadingIndex(rows: Sequence<String>) {
    private class Phrase(val word: String, val parts: List<String>) {
        val full = parts.joinToString("")

        fun matches(code: String, digraphs: Boolean, part: Int = 0, at: Int = 0): Boolean {
            if (part == parts.size) return at == code.length
            if (code.length - at < parts.size - part) return false
            val s = parts[part]
            if (code[at] != s[0]) return false
            if (code.startsWith(s, at) && matches(code, digraphs, part + 1, at + s.length)) return true
            if (s.length > 1 && matches(code, digraphs, part + 1, at + 1)) return true
            return digraphs && s.length > 2 && s[0] in "zcs" && s[1] == 'h' &&
                code.getOrNull(at + 1) == 'h' && matches(code, true, part + 1, at + 2)
        }
    }

    private val buckets = rows.mapNotNull { row ->
        val cols = row.split('\t', limit = 3)
        if (cols.size < 2 || cols[0].length !in 2..8 || cols[0].any { it !in '一'..'鿿' }) return@mapNotNull null
        val parts = cols[1].split('\'')
        if (parts.size != cols[0].length || parts.any { s -> s.isEmpty() || s.any { it !in 'a'..'z' } }) null
        else Phrase(cols[0], parts)
    }.distinctBy { it.word to it.parts }.groupBy { it.full.first() }

    private val syllables = buckets.values.asSequence().flatten().flatMap { it.parts }.toHashSet()

    // Every valid spelling starts with the first syllable plus either its
    // second letter or the next initial. Index both without changing row order.
    private val onset = buildMap<Int, MutableList<Phrase>> {
        for (bucket in buckets.values) for (phrase in bucket) {
            val first = phrase.parts[0]
            val next = phrase.parts[1][0]
            getOrPut(pair(first[0], next)) { ArrayList() }.add(phrase)
            if (first.length > 1 && first[1] != next) {
                getOrPut(pair(first[0], first[1])) { ArrayList() }.add(phrase)
            }
        }
    }
    private fun pair(first: Char, second: Char) = first.code * 128 + second.code

    data class Hit(val word: String, val typo: Boolean)

    // Only use already indexed, unambiguous full readings during an engine backlog.
    // A short syllable, a mixed code or a competing full reading needs the normal ranker.
    fun provisional(key: String): String? {
        if (key.length !in 6..40 || key.any { it !in 'a'..'z' }) return null
        var result: String? = null
        for (phrase in onset[pair(key[0], key[1])] ?: return null) {
            if (phrase.full != key) continue
            if (phrase.word.length < 3 || result != null && result != phrase.word) return null
            result = phrase.word
        }
        return result
    }

    fun exact(key: String): String? {
        if (key.length !in 3..40) return null
        return onset[pair(key[0], key[1])]?.firstOrNull { it.full == key }?.word
    }

    fun lookup(code: String, correct: Boolean): List<Hit> {
        if (code.length !in 3..40 || code.any { it !in 'a'..'z' }) return emptyList()
        // ü after j/q/x/y is written u. Try the literal spelling before any typo search.
        val folded = canonicalPinyin(code)
        if (folded != code) lookup(folded, false).takeIf { it.isNotEmpty() }?.let { return it }
        val bucket = buckets[code.first()] ?: return emptyList()
        val prefix = onset[pair(code[0], code[1])].orEmpty()
        val hits = ArrayList<Hit>(3)
        fun add(phrase: Phrase, typo: Boolean = false) {
            if (hits.size < 3 && hits.none { it.word == phrase.word }) hits.add(Hit(phrase.word, typo))
        }
        for (phrase in prefix) {
            if (code == phrase.full) add(phrase)
        }
        if (hits.isNotEmpty()) return hits
        for (phrase in prefix) {
            if (code.length < phrase.full.length && phrase.matches(code, false)) add(phrase)
            if (hits.size == 3) return hits
        }
        // Preserve the order of established single-letter initials before zh/ch/sh.
        if ("zh" in code || "ch" in code || "sh" in code) {
            for (phrase in prefix) {
                if (code.length < phrase.full.length && phrase.matches(code, true)) add(phrase)
                if (hits.size == 3) return hits
            }
        }
        if (hits.isNotEmpty() || !correct || code.length < 5) return hits
        for (phrase in bucket) {
            if (slip(code, phrase.full)) add(phrase, true)
        }
        if (hits.isNotEmpty() || code.length < 6) return hits
        // Wider edits only for a unique long reading with both ends intact.
        var only: Phrase? = null
        for (phrase in bucket) {
            if (!interiorSlip(code, phrase)) continue
            if (only != null && only.word != phrase.word) return emptyList()
            only = phrase
        }
        if (only != null) add(only, true)
        return hits
    }

    private fun slip(s: String, full: String): Boolean {
        if (s.length !in full.length..full.length + 1) return false
        var p = 0
        while (p < full.length && s[p] == full[p]) p++
        if (s.length > full.length) return p > 0 && s[p - 1] == s[p] &&
            s.regionMatches(p + 1, full, p, full.length - p)
        return p + 1 < s.length && s[p] == full[p + 1] && s[p + 1] == full[p] &&
            s.regionMatches(p + 2, full, p + 2, full.length - p - 2)
    }

    private fun interiorSlip(s: String, phrase: Phrase): Boolean {
        val full = phrase.full
        if (full.length < 7 || s.length !in full.length - 1..full.length) return false
        var p = 0
        while (p < s.length && s[p] == full[p]) p++
        if (p < 2 || p > full.length - 3) return false
        val missing = full.length - s.length
        if (missing == 1) {
            if (!s.regionMatches(p, full, p + 1, s.length - p)) return false
        } else {
            val keys = "qwertyuiop asdfghjkl zxcvbnm"
            if (kotlin.math.abs(keys.indexOf(s[p]) - keys.indexOf(full[p])) != 1 ||
                !s.regionMatches(p + 1, full, p + 1, s.length - p - 1)) return false
        }
        // A changed syllable that is itself valid is likely deliberate input.
        // For example, an omitted n may simply indicate a different syllable.
        var start = 0
        for (part in phrase.parts) {
            val end = start + part.length
            if (p < end) return s.substring(start, end - missing) !in syllables
            start = end
        }
        return false
    }
}
