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
    private class Phrase(
        val word: String, val parts: List<String>, val early: Boolean, val curated: Boolean,
        val pairScore: Int, val jointDaily: Boolean, val common: Boolean,
    ) {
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
        // Match the shared lexicon's full-word limit. The old eight-character
        // cutoff discarded long titles and names even with every syllable typed.
        if (cols.size < 2 || cols[0].length !in 2..SeeseaLexicon.MAX_PHRASE_LENGTH || cols[0].any { it !in '一'..'鿿' }) return@mapNotNull null
        val parts = cols[1].split('\'')
        if (parts.size != cols[0].length || parts.any { s -> s.isEmpty() || s.any { it !in 'a'..'z' } }) null
        else {
            val metadata = cols.getOrNull(2).orEmpty().substringAfter('\t', "")
            val source = metadata.substringBefore('\t')
            val curated = source == "daily-vocabulary" || source == "verified-vocabulary"
            // Extra sources may attest a complete pair, never its initials or a mixed reading.
            val tags = if (cols[0].length == 2 && !curated) source.split(',') else emptyList()
            val ordinary = curated || "common-readings" in tags
            val jointDaily = !ordinary && "daily-vocabulary" in tags
            val score = if (cols[0].length == 2 && (ordinary || jointDaily))
                metadata.substringAfterLast('\t').toIntOrNull() ?: 0 else 0
            val short = source == "verified-vocabulary" && score >= 100
            Phrase(cols[0], parts, short || (cols[0].length >= 3 && cols[1].length - parts.size + 1 >= 6),
                curated, score, jointDaily, source == "common-readings")
        }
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

    // Use the same onset bucket for canonical ü, full codes, four-or-more initials,
    // and one initial followed by whole syllables. A tie waits for normal ranking.
    fun provisional(code: String): String? {
        if (code.length !in 4..40 || code.any { it !in 'a'..'z' }) return null
        val key = canonicalPinyin(code)
        if (key in syllables || key.length == 4 && key.any { it in "aeiouv" }) return null
        val phrases = onset[pair(key[0], key[1])] ?: return null
        var result: String? = null
        for (phrase in phrases) {
            if (phrase.full != key) continue
            if (!phrase.early || result != null && result != phrase.word) return null
            result = phrase.word
        }
        if (result != null) return result
        val initials = key.none { it in "aeiouv" }
        if (!initials && key.length < 6) return null
        for (phrase in phrases) {
            if (key.length >= phrase.full.length || !phrase.matches(key, false)) continue
            if (!phrase.early || !phrase.curated || result != null && result != phrase.word) return null
            val rest = phrase.full.length - phrase.parts.first().length
            if (initials) {
                if (key.length != phrase.parts.size) return null
            } else if (key.length != rest + 1 ||
                !key.regionMatches(1, phrase.full, phrase.parts.first().length, rest)) return null
            result = phrase.word
        }
        return result
    }

    // Keep the unique-reading rule intact. For a contested spelling, only a
    // complete scored pair or independently attested initials can own a tap.
    fun preview(code: String, abbreviations: List<String> = emptyList()): List<String> {
        provisional(code)?.let { word ->
            if (abbreviations.all { it == word }) return listOf(word)
        }
        if (code.length !in 4..12 || code.any { it !in 'a'..'z' }) return emptyList()
        val key = canonicalPinyin(code)
        if (key in syllables) return emptyList()
        val phrases = onset[pair(key[0], key[1])] ?: return emptyList()
        if (abbreviations.size > 1) {
            if (abbreviations.size > 3 || key.length !in 4..6 || key.any { it in "aeiouv" })
                return emptyList()
            return abbreviations.takeIf { words ->
                words.all { word ->
                    phrases.any { phrase ->
                        phrase.curated && phrase.early && phrase.word == word && phrase.parts.size == key.length &&
                            key.indices.all { i -> phrase.parts[i][0] == key[i] }
                    }
                }
            }.orEmpty()
        }
        if (key.length == 4) {
            // A partial dictionary may not list the unsplit syllable (e.g. xi'an / xian).
            if (key[2] in "aeiouv") return emptyList()
            val only = phrases.singleOrNull { it.full == key } ?: return emptyList()
            return if (only.curated && only.pairScore >= 4 && abbreviations.all { it == only.word } &&
                only.parts.size == 2 && only.parts.all { it.length == 2 } &&
                phrases.none { it !== only && it.matches(key, true) }) listOf(only.word) else emptyList()
        }
        // The abbreviation table also stores full spellings. An identical alias is
        // harmless only when the exact reading has no competing word or segmentation.
        if (abbreviations.size == 1) {
            val only = phrases.singleOrNull { it.full == key } ?: return emptyList()
            return abbreviations.takeIf { only.pairScore >= 100 && it[0] == only.word }.orEmpty()
        }
        val pairs = phrases.filter { phrase ->
            phrase.full == key && phrase.pairScore >= 100 &&
                // A secondary source cannot displace an established full-reading leader.
                (!phrase.jointDaily || phrases.none { it !== phrase && it.full == key })
        }.sortedByDescending { it.pairScore }
        if (pairs.size > 1 && pairs[0].pairScore == pairs[1].pairScore) return emptyList()
        return pairs.take(3).map { it.word }
    }

    /** A second source may fill a blank preview, never disambiguate a contested reading. */
    fun supportedPreview(
        code: String, spelled: (String) -> List<String>, frequency: (String) -> Int,
    ): List<String> {
        if (code.length !in 4..10 || code.any { it !in 'a'..'z' } || code in syllables) return emptyList()
        val bucket = onset[pair(code[0], code[1])].orEmpty()
        if (code.length <= 6 && code.none { it in "aeiouv" }) {
            val only = bucket.singleOrNull { it.matches(code, false) } ?: return emptyList()
            if (!only.common || !only.early || only.parts.size != code.length ||
                code.indices.any { only.parts[it][0] != code[it] }) return emptyList()
            return if (spelled(only.full).singleOrNull() == only.word) listOf(only.word) else emptyList()
        }
        if (code.length < 6 || 'v' in code) return emptyList()
        // A verified full pair can have a low source score. Require independent
        // agreement with the packed dictionary and reject competing segmentations.
        val match = bucket.firstOrNull { it.matches(code, true) }
        if (match != null) {
            if (match.full != code || !match.curated || match.parts.size != 2 || match.pairScore <= 0 ||
                match.parts.any { it.length < 2 } ||
                bucket.any { it !== match && it.matches(code, true) }) return emptyList()
            return if (spelled(code).firstOrNull() == match.word) listOf(match.word) else emptyList()
        }
        // A full pair must have just one syllable boundary. Never pick a segmentation by frequency.
        (1 until code.length).singleOrNull { code.take(it) in syllables && code.drop(it) in syllables }
            ?: return emptyList()
        val words = spelled(code)
        // The caller requests one extra entry to detect a truncated bucket. SLX1 supplies
        // exact letters in dictionary order. Do not sort, and check the entire bounded tail.
        if (words.size !in 3..12 || words.any { w -> w.length != 2 || w.any { it !in '一'..'鿿' } }) return emptyList()
        val first = frequency(words[0])
        val second = frequency(words[1])
        val third = frequency(words[2])
        if (first < 1000 || first * 2L < second * 3L || second <= third || third < 100 ||
            (3 until words.size).any { frequency(words[it]) >= third }) return emptyList()
        return words.take(3)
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
            // A fully spelled name can have several equally valid transliterations.
            // Give those exact readings room without expanding noisy typo suggestions.
            if (hits.size >= 3 && (phrase.full != code || hits.size >= 8)) return
            if (hits.none { it.word == phrase.word }) hits.add(Hit(phrase.word, typo))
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
