// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.CommonReadings.Continuation

internal data class CommonReadingEntry(val word: String, val reading: String)

/** Mixed full/initial spellings and their unambiguous completions, populated at index build time. */
internal class MixedReadingIndex(private val scores: Map<String, Int>, private val keys: String) {
    // A mixed spelling always starts with the first two letters of the first
    // syllable or the first two initials. Index those two possibilities only.
    private val mixed = HashMap<String, MutableList<CommonReadingEntry>>()

    // Two phrases can share a spoken three-syllable stem, e.g. 常觉亏欠 / 常觉愧疚.
    // Keep them as alternatives only. A third match or a different stem cancels the pair.
    private val shared = HashMap<String, List<String>>()
    // Built with the dictionary, never from user text. A collision has no unique completion.
    private val continuations = HashMap<String, Continuation?>()

    // Keep the first-initial path in the same index as the final candidate strip.
    // Only nominated phrases get a preview. A competing mixed spelling cancels it.
    private val quick = HashMap<String, String>()

    fun nominate(entry: CommonReadingEntry) {
        if (entry.word.length !in 3..5 || entry.reading.indexOf(' ') < 2) return
        val code = entry.reading.first() + entry.reading.substringAfter(' ').replace(" ", "")
        if (code.length in 5..14) quick[code] = entry.word
    }

    fun preview(code: String): String? {
        val target = quick[code] ?: return null
        return target.takeIf { words(code, false, {}, { _, _ -> }).singleOrNull() == target }
    }

    fun compressedHead(code: String, choices: List<String>): String? {
        var leader: String? = null
        for ((word, reading) in bucket(code).orEmpty()) {
            if (word.length !in 3..5 || word !in choices ||
                reading.first() != code.first() ||
                reading.substringAfter(' ').replace(" ", "") != code.drop(1)) continue
            if (leader != null && word != leader) return null
            leader = word
        }
        return leader
    }

    fun sharedEndings(code: String): List<String> = shared[code].orEmpty()
    fun continuation(code: String): Continuation? = continuations[code]

    // A null value means that several completions collided. It still blocks a partial guess.
    fun hasPrefix(code: String): Boolean = code in continuations
    fun bucket(code: String): List<CommonReadingEntry>? = mixed[code.take(2)]

    fun indexPrefixes(entry: CommonReadingEntry, fullKey: String, shortKey: String) {
        val prefix = fullKey.take(2)
        mixed.getOrPut(prefix) { ArrayList() }.add(entry)
        if (fullKey[1] != shortKey[1]) mixed.getOrPut(shortKey.take(2)) { ArrayList() }.add(entry)
    }

    fun indexCompletion(word: String, reading: String, typed: String) {
        if (word.length !in 3..10 || typed.length > 40 || word.any { it !in '㐀'..'鿿' }) return
        val score = scores[word] ?: 0
        // Short, frequent homophones need more input. Long phrases can be unique
        // even if the frequency table has no entry for the whole sentence.
        if (word.length == 4 && score in 1..99) return
        val syllables = reading.split(' ')
        fun register(key: String, start: Int, last: Int) {
            val item = Continuation(word, last, reading)
            for (size in start until key.length) {
                val prefix = key.take(size)
                val previous = continuations[prefix]
                if (previous == null && prefix !in continuations) continuations[prefix] = item
                else if (previous != item) {
                    if (previous != null && size == last && last == previous.lastStart && key == typed &&
                        word.length == 4 && previous.word.length == 4 && word.take(2) == previous.word.take(2) &&
                        reading.substringBeforeLast(' ') == previous.reading.substringBeforeLast(' ')) {
                        shared[prefix] = listOf(previous.word, word)
                    } else if (prefix in shared && word !in shared.getValue(prefix)) shared.remove(prefix)
                    continuations[prefix] = null
                }
            }
        }
        val last = typed.length - syllables.last().length
        val start = when (word.length) {
            3 -> maxOf(5, last + 1)
            4 -> maxOf(7, syllables[0].length + syllables[1].length + 1)
            else -> maxOf(9, last - syllables[word.length - 2].length + 1)
        }
        register(typed, start, last)
        // Only one mixed path per word. The compressed head must already
        // include every preceding initial, never infer an omitted syllable.
        if (word.length in 4..8 && syllables.last().length >= 3) {
            val mixedHead = syllables.dropLast(1).joinToString("") { it.take(1) }
            register(mixedHead + syllables.last(), maxOf(5, mixedHead.length + 2), mixedHead.length)
        }
    }

    inline fun words(code: String, nine: Boolean, onMatch: (String) -> Unit,
                                  onPartial: (String, String?) -> Unit): List<String> {
        if (code.length !in 4..40) return emptyList()
        val bucket = mixed[code.take(2)] ?: return emptyList()
        val result = ArrayList<String>(4)
        for ((word, reading) in bucket) {
            if (word.length >= code.length || reading.length - word.length + 1 <= code.length) continue
            // Each set bit is a reachable input offset. Consume one initial or
            // a whole syllable, without enumerating 2^n spelling variants.
            var offsets = 1L
            var previousFull = 0L
            var start = 0
            while (start < reading.length && offsets != 0L) {
                val end = reading.indexOf(' ', start).let { if (it < 0) reading.length else it }
                var next = 0L
                var fullEnds = 0L
                while (offsets != 0L) {
                    val at = offsets.countTrailingZeroBits()
                    offsets = offsets and (offsets - 1)
                    if (at >= code.length) continue
                    for (pos in start until end) {
                        val c = reading[pos]
                        val i = at + pos - start
                        if (i >= code.length || code[i] != (if (nine) keys[c - 'a'] else c)) break
                        // Reuse reachable offsets. Require a mixed head and two or more
                        // letters of the final syllable without indexing permutations.
                        if (!nine && end == reading.length && i == code.lastIndex && pos > start &&
                            pos + 1 < end && code.length >= 7 && word.length in 4..8 &&
                            at > word.length - 1 && at < start - (word.length - 1) &&
                            word.all { it in '㐀'..'鿿' }) {
                            // Keep the penultimate syllable only when the matcher actually
                            // consumed it in full. An initial cannot rule out a homophone.
                            val previous = if (previousFull and (1L shl at) != 0L)
                                reading.substring(0, start - 1).substringAfterLast(' ') else null
                            onPartial(word, previous)
                        }
                        if (!nine && pos + 1 == end && pos > start) fullEnds = fullEnds or (1L shl (i + 1))
                        // Only letter input has unambiguous two-letter retroflex initials.
                        val onset = !nine && pos == start + 1 && c == 'h' && reading[start] in "zcs"
                        if (pos == start || onset || pos + 1 == end) next = next or (1L shl (i + 1))
                    }
                }
                previousFull = fullEnds
                offsets = next
                start = end + 1
            }
            if ((offsets and (1L shl code.length)) != 0L) {
                if (!nine) onMatch(reading)
                if (word !in result) result.add(word)
            }
            if (result.size == (if (nine && code.length <= 6) 16 else 4)) break
        }
        return result
    }

    /** Decode only the leader. A single digit is ambiguous outside this attested reading. */
    fun spelling(bucket: List<CommonReadingEntry>?, word: String, code: String): String? {
        for (entry in bucket ?: return null) {
            if (entry.word != word || entry.reading.length - word.length + 1 <= code.length) continue
            val parts = entry.reading.split(' ')
            val failed = LongArray(parts.size)
            val out = StringBuilder()
            fun visit(i: Int, at: Int): Boolean {
                if (i == parts.size) return at == code.length
                if (code.length - at < parts.size - i || (failed[i] and (1L shl at)) != 0L) return false
                val part = parts[i]
                val key = buildString(part.length) {
                    for (letter in part) append(keys[letter - 'a'])
                }
                val saved = out.length
                if (part.length > 1 && code.startsWith(key, at)) {
                    if (saved > 0) out.append(' ')
                    out.append(part)
                    if (visit(i + 1, at + part.length)) return true
                    out.setLength(saved)
                }
                if (code[at] == key.first()) {
                    if (saved > 0) out.append(' ')
                    out.append(part.first())
                    if (visit(i + 1, at + 1)) return true
                    out.setLength(saved)
                }
                failed[i] = failed[i] or (1L shl at)
                return false
            }
            if (visit(0, 0)) return out.toString()
        }
        return null
    }
}
