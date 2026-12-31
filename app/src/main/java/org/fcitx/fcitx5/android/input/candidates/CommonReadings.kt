// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import android.content.Context
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon

/** Immutable after publication. Both keyboards query the same readings and keep their own commit paths. */
internal class CommonReadings private constructor(private val scores: Map<String, Int> = emptyMap()) {
    private data class Entry(val word: String, val reading: String)
    // A mixed spelling always starts with the first two letters of the first
    // syllable or the first two initials. Index those two possibilities only.
    private val mixed = HashMap<String, MutableList<Entry>>()

    internal data class Continuation(val word: String, val lastStart: Int, val reading: String)
    // Two phrases can share a spoken three-syllable stem, e.g. 常觉亏欠 / 常觉愧疚.
    // Keep them as alternatives only. A third match or a different stem cancels the pair.
    private val shared = HashMap<String, List<String>>()
    fun sharedEndings(code: String): List<String> =
        if (full[code].isNullOrEmpty()) shared[code].orEmpty() else emptyList()
    // Built with the dictionary, never from user text. A collision has no unique completion.
    private val continuations = HashMap<String, Continuation?>()
    fun continuation(code: String): Continuation? =
        if (code.length in 5..39 && full[code].isNullOrEmpty()) continuations[code] else null

    private fun indexCompletion(word: String, reading: String, typed: String) {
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

    private inline fun mixedWords(code: String, nine: Boolean, onMatch: (String) -> Unit,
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
                        if (i >= code.length || code[i] != (if (nine) KEYS[c - 'a'] else c)) break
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

    private val longReadings = LongReadingIndex()
    private val full = HashMap<String, MutableList<Entry>>()
    private val short = HashMap<String, MutableList<String>>()
    // Full syllable + initial can collide with a full bucket of pure initials.
    // This supplemental index is consulted only after the front row is ranked.
    private val mixedTail = HashMap<String, MutableList<String>>()
    private val priorityMixed = HashMap<String, MutableList<String>>()

    // The ordinary abbreviation pool and full-syllable buckets are independently
    // capped. Preserve verified shortcuts even when neither pool still has space.
    fun priorityGrid(code: String, visible: List<String>): List<String> = when (code.length) {
        2 -> preferred[code].orEmpty().take(12).let { pool ->
            if (pool.size < 4) pool else {
                // When frequent letter groups have several readings, give each
                // such group a second option before filling out the remainder.
                val front = visible.take(3)
                val peers = pool.groupBy { longInitials[it] }.values
                    .sortedByDescending { group -> group.size + if (group.first() in front) 2 else 0 }
                    .mapNotNull { it.getOrNull(1) }
                peers + pool.filterNot { it in peers }
            }
        }
        in 3..6 -> priorityMixed[code].orEmpty().take(4)
        else -> emptyList()
    }

    private var mixedGroups: MutableMap<String, String>? = HashMap()

    // A run like 5426 can mean jian, lian or jiao. Interleave syllables once at
    // index construction so a single spelling cannot consume the expanded grid.
    private fun balanceMixed() {
        val groups = mixedGroups ?: return
        for (pool in mixedTail.values) {
            if (pool.size < 2) continue
            val buckets = pool.groupBy { groups[it] }.values
            if (buckets.size == 1) continue
            pool.clear()
            for (rank in 0 until buckets.maxOf { it.size }) {
                for (bucket in buckets) bucket.getOrNull(rank)?.let(pool::add)
            }
        }
        mixedGroups = null
    }

    // Only attested initials are promoted. This small list is independent of the
    // source-file order and never changes letter input or complete readings.
    private val verifiedPairs = HashSet<String>()
    // Prepared once during lexicon loading. The first six/twelve core tickets stay
    // in source order; only unseen, ranked initials compete for the expanded tail.
    private val namedEntities = HashSet<String>()
    private val secondaryNames = HashSet<String>()

    // The lexicon gives reviewed supplements without corpus frequency a
    // one-point source bonus. Preserve deliberate short everyday readings.
    internal fun supplementalScore(word: String): Int =
        if (word.length >= 3 || word in secondaryNames) scores[word] ?: 0 else 0
    private val rankedTail = HashMap<String, List<String>>()
    private fun prepareTail() {
        if (scores.isEmpty()) return
        for ((digits, entries) in byInitials) {
            if (digits.length !in 2..3 || entries.size <= 6) continue
            val words = entries.map { it.first }.distinct().filter { (scores[it] ?: 0) > 0 }
                .sortedByDescending { scores[it] }.take(32)
            if (words.isNotEmpty()) rankedTail[digits] = words
        }
    }
    private val preferred = HashMap<String, MutableList<String>>()
    private var externalInitials = emptyList<String>()

    // Reuse the full table for priority words outside the compact vocabulary.
    // A missing or not-yet-loaded reading never creates a candidate.
    fun externalInitial(code: String, reading: (String) -> String?): String? {
        if (code.length !in 2..4) return null
        return externalInitials.firstOrNull { word ->
            if (word.length != code.length) return@firstOrNull false
            val letters = reading(word)?.split('\'') ?: return@firstOrNull false
            letters.size == code.length && letters.indices.all { i ->
                val first = letters[i].firstOrNull() ?: return@all false
                first in 'a'..'z' && KEYS[first - 'a'] == code[i]
            }
        }
    }

    private val conversationStarts = HashMap<String, Int>()

    // One slot for an everyday reply, without changing either leading corpus
    // choice or inventing a character outside the engine's prefix candidates.
    fun balancePrefix(words: List<String>): List<String> {
        if (words.size < 4) return words
        val best = words.take(12).maxByOrNull { conversationStarts[it] ?: 0 } ?: return words
        if ((conversationStarts[best] ?: 0) < 4 || words.indexOf(best) < 3) return words
        return words.toMutableList().apply { remove(best); add(2, best) }
    }

    // This separate pool is offered after normal choices only. It cannot evict
    // exact spellings or change the number of auxiliary tickets on the letter keyboard.
    // Reserve a few grid positions before native partial matches fill the first page.
    // The front eight results (including personal choices) must never move.
    fun reserveMixed(code: String, words: List<String>, blocked: Set<String>): List<String> {
        val pool = mixedTail[code] ?: return words
        if (words.size <= 8) return words
        val front = words.take(8)
        val extras = pool.asSequence().filter { it !in blocked && it !in front && it in words }.take(8).toList()
        if (extras.isEmpty()) return words
        return front + extras + words.drop(8).filterNot { it in extras }
    }

    /** Pure two-letter initials must not be capped by the six strip tickets, or
     * matched by a digit collision (e.g. wx and yy both map to 99). */
    fun letterTail(code: String, visible: Array<String>): List<String> {
        if (code.length != 2 || code.any { it !in 'a'..'z' }) return emptyList()
        val key = digits(code)
        val ranked = rankedTail[key].orEmpty().asSequence()
        return (ranked + byInitials[key].orEmpty().asSequence().map { it.first })
            .filter { longInitials[it] == code && it !in visible }.distinct().take(16).toList()
    }

    /** Preserve the visible head. Give unseen, verified letter pairs a chance before
     * filling the remaining positions with homophones of the same syllable. */
    fun diversifyShort(code: String, words: List<String>): List<String> {
        if (code.length != 2 || words.size <= 5) return words
        val pool = preferred[code] ?: return words
        val seen = words.take(3).mapNotNullTo(hashSetOf()) { longInitials[it] }
        val extra = pool.asSequence().filter { word ->
            word.length == 2 && word in words && longInitials[word]?.let(seen::add) == true
        }.take(2).toList()
        if (extra.isEmpty()) return words
        return words.take(3) + extra + words.drop(3).filterNot(extra::contains)
    }

    // A short T9 bucket can contain hundreds of words. Cross-check against
    // the preloaded frequency table; the table alone cannot introduce words.
    fun gridInitials(code: String, visible: List<String>, blocked: Set<String>,
                     scores: Map<String, List<PinyinAbbrevIndex.Entry>>): List<String> {
        if (code.length !in 2..3 || scores.isEmpty()) return emptyList()
        val bucket = byInitials[code] ?: return emptyList()
        if (bucket.size < 9) return emptyList()
        val front = visible.take(8)
        val verified = LinkedHashMap<String, Float>()
        for ((word, _) in bucket) {
            if (word in blocked || word in front) continue
            val letters = longInitials[word] ?: continue
            val entry = scores[letters]?.firstOrNull { it.word == word } ?: continue
            verified[word] = entry.score
        }
        val ranked = verified.keys.sortedByDescending { verified.getValue(it) }.take(6)
        if (code.length != 2) return ranked
        // Short codes collide heavily. Keep a bounded second row for curated
        // everyday words and names missing from the frequency corpus.
        val extra = LinkedHashSet<String>()
        fun eligible(word: String) = word !in blocked && word !in front && word !in ranked
        preferred[code].orEmpty().asSequence().filter(::eligible).take(5).toCollection(extra)
        // Do not let a full priority bucket starve all unseen names or terms.
        bucket.asSequence().map { it.first }
            .filter { it in verifiedPairs && it !in extra && eligible(it) }
            .distinct().take(3).toCollection(extra)
        return ranked + extra
    }

    fun extraInitials(code: String, visible: Collection<String>, blocked: Set<String>,
                      overflow: List<String> = emptyList()): List<String> {
        if (code.length > 6) return overflow.filterNot { it in blocked || it in visible }
        val bucket = byInitials[code].orEmpty()
        val extra = mixedTail[code].orEmpty()
        // A numeric prefix can match many readings. Keep overflow out of strip tickets.
        if (bucket.isEmpty() && extra.isEmpty() && overflow.isEmpty()) return emptyList()
        val seen = visible.toHashSet()
        val result = ArrayList<String>()
        for (word in extra) {
            if (word !in blocked && seen.add(word)) result.add(word)
            if (result.size == 8) break
        }
        // Dense two-digit buckets need a second page without moving the first page.
        val limit = if (code.length == 2 && bucket.size > 48) 48 else 24
        for (word in rankedTail[code].orEmpty()) {
            if (result.size >= 16) break
            if (word !in blocked && seen.add(word)) result.add(word)
        }
        // Make room in the expanded list for attested names before applying
        // the source-order cap. Never promote a name over an everyday exact hit.
        if (bucket.size > limit && namedEntities.isNotEmpty()) {
            for ((word, _) in bucket) {
                if (result.size >= 20) break
                if (word in namedEntities && word !in blocked && seen.add(word)) result.add(word)
            }
        }
        for ((word, _) in bucket) {
            if (word !in blocked && seen.add(word)) result.add(word)
            if (result.size == limit) break
        }
        for (word in overflow) {
            if (result.size >= 36) break
            if (word !in blocked && seen.add(word)) result.add(word)
        }
        return result
    }

    // Keep the decoder's best path, but place unsupported long splices after
    // shorter alternatives. Only inspect the visible end of a potentially large list.
    // Make one distinct four-initial phrase visible on a crowded T9 page.
    // Retain both leaders, all exact readings and the original commit tickets.
    fun balanceFourDigits(code: String, words: List<String>, hits: Matches,
                          segment: (String) -> Boolean = { false }): List<String> {
        if (code.length != 4 || code.any { it !in '2'..'9' } || words.size < 4 ||
            hits.contextual || words[2] in hits.exact) return words
        val priority = hits.priorityInitials.firstOrNull { it.length == 4 && initialsOf(it, code) != null }
        val limit = minOf(16, words.size)
        val from = if (priority != null) {
            (3 until limit).firstOrNull { words[it] == priority }
        } else {
            // Two phrases starting with the same pair compete for one visible
            // slot. Require independent frequency evidence for a different pair.
            val second = words[1]
            if (second.length != 4 || words[2].length != 4 ||
                !second.regionMatches(0, words[2], 0, 2)) return words
            (3 until limit).filter { i ->
                val candidate = words[i]
                candidate.length == 4 && (scores[candidate] ?: 0) >= 100 &&
                    !candidate.regionMatches(0, second, 0, 2) &&
                    !candidate.regionMatches(0, words[0], 0, 2) && initialsOf(candidate, code) != null
            }.maxByOrNull { scores[words[it]] ?: 0 }
        } ?: return words
        if (segment(words[from])) return words
        // Keep the first literal segment in reach. Inserting a whole phrase
        // after it preserves both the prefix action and its syllable span.
        val slot = if (segment(words[2])) 3 else 2
        if (from <= slot || words[slot] in hits.exact || segment(words[slot])) return words
        return words.toMutableList().apply { add(slot, removeAt(from)) }
    }

    fun orderAlternatives(words: List<String>, completion: String?, matches: Matches, protected: Set<String>): List<String> {
        if (words.size < 2) return words
        val head = words.first()
        val trusted = if (head.length == 4 && head !in protected && head !in scores &&
            head !in matches.words && head.all { it in '㐀'..'鿿' } && !matches.contextual) {
            matches.exact.singleOrNull { it.length == 4 && (scores[it] ?: 0) >= 100 && it in words }
        } else null
        val first = completion?.takeIf { it in words } ?: trusted ?: head
        val result = arrayListOf(first)
        val deferred = arrayListOf<String>()
        for (word in words) {
            if (word == first) continue
            if (result.size < 6 && word.length >= 4 &&
                word !in protected && word !in matches.exact && word !in matches.abbreviated &&
                word !in matches.priorityInitials && word !in scores && word.all { it in '㐀'..'鿿' }
            ) deferred.add(word) else result.add(word)
        }
        result.addAll(minOf(6, result.size), deferred)
        return result
    }

    // A six-letter syllable and an onset can collide with a weak shorter
    // segmentation. Compare only verified completions with a clear frequency gap.
    fun longCompletion(code: String, candidates: List<String>, head: String?): String? {
        if (code.length != 7 || head == null || candidates.isEmpty()) return null
        val numeric = code.first().isDigit()
        val bucket = longPairs[if (numeric) code else digits(code)] ?: return null
        val best = bucket.firstOrNull {
            (numeric || it.reading.replace(" ", "") == code) && it.word in candidates
        }?.word ?: return null
        return best.takeIf { it != head && (scores[it] ?: 0) >= maxOf(100, 4 * (scores[head] ?: 0)) }
    }

    // While the next syllable is still an initial, prefer the same attested
    // homophone as the completed spelling. Never compare by digits alone.
    fun partialLeader(code: String, matches: Matches, head: String?): String? {
        if (matches.exact.isEmpty() && code.all { it in 'a'..'z' }) {
            longCompletion(code, matches.abbreviated, head)?.let { return it }
            // One initial followed by complete syllables (w + yi + wei). A frequent
            // one-character prefix is still partial. Preserve attested two-word heads.
            if (code.length in 5..14 && head != null && head.length in 1..2 &&
                head !in matches.abbreviated && matches.abbreviated.any { it.length in 3..5 } &&
                (head.length == 1 || (head !in verifiedPairs && head !in scores &&
                    !org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.has(head)))) {
                var leader: String? = null
                for ((word, reading) in mixed[code.take(2)].orEmpty()) {
                    if (word.length !in 3..5 || word !in matches.abbreviated ||
                        reading.first() != code.first() ||
                        reading.substringAfter(' ').replace(" ", "") != code.drop(1)) continue
                    if (leader != null && word != leader) return null
                    leader = word
                }
                if (leader != null) return leader
            }
        }
        if (code.length !in 3..7 || head?.length != 2 || matches.exact.isNotEmpty() ||
            head !in matches.abbreviated || code.any { it !in 'a'..'z' }) return null
        val choice = matches.abbreviated.firstOrNull() ?: return null
        if (choice == head || choice.length != 2) return null
        val initials = "${code.first()}${code.last()}"
        val entries = byInitials[digits(initials)] ?: return null
        val prefix = code.dropLast(1) + " " + code.last()
        for ((word, key) in entries) {
            if (word != choice) continue
            val reading = readingOf(choice, key) ?: continue
            if (reading.startsWith(prefix) && readingOf(head, key) == reading) return choice
        }
        return null
    }

    fun appInitial(code: String, apps: Set<String>): String? {
        if (code.length !in 3..4 || apps.isEmpty()) return null
        return if (code.first().isDigit()) byInitials[code]?.firstOrNull { it.first in apps }?.first
        else short[code]?.firstOrNull { it in apps && longInitials[it] == code }
    }

    private val longInitials = HashMap<String, String>()

    // Index references to existing strings, not a separate learning store. Keep
    // genuine initials distinct from mixed spellings even past the display quota.
    private val byInitials = HashMap<String, MutableList<Pair<String, String>>>()
    fun initialWords(code: String): List<Pair<String, String>> = byInitials[code].orEmpty()

    /** A tapped short spelling must not fall back to a different T9 homonym. */
    fun initialSelection(code: String, letters: String, blocked: Set<String>): List<String> {
        if (code.length !in 2..8 || letters.length != code.length || letters.any { it !in 'a'..'z' } || digits(letters) != code) return emptyList()
        return initialWords(code).asSequence().map { it.first }
            .filter { longInitials[it] == letters && it !in blocked }.distinct().take(16).toList()
    }

    // A six-letter syllable plus one initial collides with arbitrary sentence splices.
    // Index these rare pairs separately so the ordinary abbreviation quota cannot evict them.
    private val longPairs = HashMap<String, MutableList<Entry>>()

    fun longHeadPairs(code: String, selected: String?, blocked: Set<String>): List<String> {
        val entries = longPairs[code] ?: return emptyList()
        val initials = hashSetOf<Char>()
        val first = arrayListOf<String>()
        val rest = arrayListOf<String>()
        for ((word, spelling) in entries) {
            if (word in blocked || (selected != null && !spelling.startsWith("$selected "))) continue
            if (initials.add(spelling.last())) first.add(word) else rest.add(word)
        }
        return first + rest
    }

    fun initialsOf(word: String, code: String): String? =
        longInitials[word]?.takeIf { digits(it) == code }

    /** The narrow column cannot display an entire mixed run. Use only verified
     * leading syllables (or initials), never a guessed digit-to-letter mapping. */
    fun sideHints(code: String, blocked: Set<String>): Map<String, String> {
        if (code.length !in 5..40) return emptyMap()
        val result = linkedMapOf<String, String>()
        longPairs[code]?.forEach { (word, spelling) ->
            if (word !in blocked) result[word] = spelling.substringBefore(' ')
        }
        for (word in lookup(code, false).abbreviated.take(16)) {
            if (word in blocked) continue
            val spelling = previewSpelling(word, code) ?: continue
            val first = spelling.substringBefore(' ')
            val label = first.takeIf { it.length <= 6 } ?: continue
            if (label.isNotEmpty() && NineKeyInitialsFilter.apply(code, label) == label)
                result[word] = label
        }
        return result
    }

    fun commitSpelling(word: String, digits: String): String? =
        (readingOf(word, digits) ?: previewSpelling(word, digits))
            ?.filter { it in 'a'..'z' }?.takeIf { it.isNotEmpty() }

    /** Only the winner needs an inverse spelling. Do not decode each digit in isolation. */
    fun previewSpelling(word: String, code: String): String? {
        if (word.length < 2 || code.length !in word.length..40) return null
        if (word.length == code.length) return initialsOf(word, code)
        longPairs[code]?.firstOrNull { it.word == word }?.let { return it.reading }
        val bucket = if (word.length == 2) {
            val heads = longInitials[word] ?: return null
            val key = byInitials[digits(heads)]?.firstOrNull { it.first == word }?.second ?: return null
            full[key]
        } else mixed[code.take(2)]
        for (entry in bucket ?: return null) {
            if (entry.word != word || entry.reading.length - word.length + 1 <= code.length) continue
            val parts = entry.reading.split(' ')
            val failed = LongArray(parts.size)
            val out = StringBuilder()
            fun visit(i: Int, at: Int): Boolean {
                if (i == parts.size) return at == code.length
                if (code.length - at < parts.size - i || (failed[i] and (1L shl at)) != 0L) return false
                val part = parts[i]
                val key = digits(part)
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

    private fun add(word: String, reading: String, priority: Map<String, Int>) {
        if (word.length !in 2..SeeseaLexicon.MAX_PHRASE_LENGTH) return
        // One scan instead of splitting each syllable into a String and joining
        // it three times. Preserve the canonical single-space form for locking.
        val normalized = StringBuilder(reading.length)
        val spelling = StringBuilder(reading.length)
        val heads = StringBuilder(word.length)
        var boundary = true
        for (letter in reading) {
            if (letter == ' ' || letter == '\'') {
                boundary = true
                continue
            }
            if (letter !in 'a'..'z') return
            if (boundary) {
                if (heads.length == word.length) return
                if (heads.isNotEmpty()) normalized.append(' ')
                heads.append(letter)
                boundary = false
            }
            normalized.append(letter)
            spelling.append(letter)
        }
        if (heads.length != word.length) return
        val entry = Entry(word, normalized.toString())
        val letters = spelling.toString()
        indexCompletion(word, entry.reading, letters)
        val initials = heads.toString()
        val fullDigits = digits(letters)
        val initialDigits = digits(initials)
        if (word.length == 2 && entry.reading.indexOf(' ') == 6 && letters.length > 7) {
            val code = fullDigits.take(7)
            val bucket = longPairs.getOrPut(code) { ArrayList() }
            if (bucket.none { it.word == word }) bucket.add(Entry(word, entry.reading.take(8)))
        }
        if (word.length >= 3 && letters.length > word.length + 1) {
            fun indexPrefixes(fullKey: String, shortKey: String) {
                val prefix = fullKey.take(2)
                mixed.getOrPut(prefix) { ArrayList() }.add(entry)
                if (fullKey[1] != shortKey[1]) mixed.getOrPut(shortKey.take(2)) { ArrayList() }.add(entry)
            }
            indexPrefixes(letters, initials)
            indexPrefixes(fullDigits, initialDigits)
        }
        if (initials != letters) {
            longInitials.putIfAbsent(word, initials)
            if (word.length <= 8) {
                val bucket = byInitials.getOrPut(initialDigits) { ArrayList() }
                val item = word to fullDigits
                if (item !in bucket) bucket.add(item)
            }
        }
        if (word in priority && initials != letters) {
            // Keep two-letter codes (often valid syllables) native. For longer
            // consonant-only abbreviations require an exact spelling, not a T9 collision.
            if (initials.length in 3..8 && initials.none { it in "aeiouv" }) {
                val letterBucket = preferred.getOrPut(initials) { ArrayList() }
                if (word !in letterBucket) {
                    letterBucket.add(word)
                    letterBucket.sortBy { priority.getValue(it) }
                }
            }
            val bucket = preferred.getOrPut(initialDigits) { ArrayList() }
            if (word !in bucket) {
                bucket.add(word)
                bucket.sortBy { priority.getValue(it) }
            }
        }
        // Match the colloquial input without teaching the pronunciation index 哟 = yao.
        if (word == "哟西" && letters == "yoxi") {
            full.getOrPut("yaoxi") { ArrayList(1) }.add(entry)
            // Nine-key preedit must encode all five pressed keys, not the four of yo xi.
            full.getOrPut(digits("yaoxi")) { ArrayList(1) }.add(Entry(word, "yao xi"))
        }
        for (code in listOf(letters, fullDigits)) {
            if (code !in full) longReadings.add(code)
            val bucket = full.getOrPut(code) { ArrayList(1) }
            if (entry !in bucket) bucket.add(entry)
        }
        // First syllable plus initials and the converse are common in crowded short-code buckets.
        for (key in listOf(initials, entry.reading.substringBefore(' ') + initials.drop(1), initials.dropLast(1) + entry.reading.substringAfterLast(' '))) {
            if (key == letters) continue
            for (code in listOf(key, digits(key))) {
                if (code.length in 3..6 && code.first().isDigit() && key != initials && word.length == 2) {
                    if (word in priority) {
                        val leaders = priorityMixed.getOrPut(code) { ArrayList() }
                        if (word !in leaders) {
                            leaders.add(word)
                            leaders.sortBy { priority.getValue(it) }
                        }
                    }
                    val tail = mixedTail.getOrPut(code) { ArrayList(1) }
                    if (tail.size < 24 && word !in tail) {
                        tail.add(word)
                        mixedGroups?.putIfAbsent(word, entry.reading.substringBefore(' '))
                    }
                }
                val bucket = short.getOrPut(code) { ArrayList(1) }
                if (word in bucket) continue
                // Mixed T9 codes share a bucket with pure initials. Give a known
                // full syllable a slot even when 12 unrelated initialisms arrived first.
                if (key != initials && code.first().isDigit() && word in priority) {
                    val rank = priority.getValue(word)
                    val slot = bucket.indexOfFirst { (priority[it] ?: Int.MAX_VALUE) > rank }
                    if (slot >= 0) bucket.add(slot, word) else bucket.add(word)
                    if (bucket.size > 12) bucket.removeAt(12)
                } else if (bucket.size < 12) bucket.add(word)
            }
        }
    }

    /** A mixed abbreviation must not push a much stronger, complete reading off the strip.
     * Compare only candidates already on this page, with no personal or syllable lock. */
    fun restoreEvidence(words: List<String>, hits: Matches): List<String> {
        val head = words.firstOrNull() ?: return words
        if (head.length <= 1 || head in hits.exact || hits.contextual) return words
        val winner = hits.exact.firstOrNull { it in words }
            ?: hits.correction?.takeIf { it in words && hits.abbreviated.isEmpty() } ?: return words
        if (head !in hits.abbreviated && head.length <= winner.length) return words
        if ((scores[winner] ?: 0) < maxOf(100, 4 * (scores[head] ?: 0))) return words
        return words.toMutableList().apply { remove(winner); add(0, winner) }
    }

    // While a key batch is pending, only a complete, unambiguous city question
    // can reuse the normal question rule. Never trigger the correction search,
    // word-to-reading index rebuild or asset loading on this preview path.
    internal fun provisionalQuestion(
        code: String, table: NineKeyFull?, hidden: (String) -> Boolean
    ): String? {
        if (table == null || code.length !in 10..24 || code.any { it !in 'a'..'z' }) return null
        val (start, subject) = questionStart(code) ?: return null
        if (code.length < start.length + 5 || code in full || code in short || code in preferred ||
            table.spelledWords(code, 1).isNotEmpty()) return null
        val body = code.substring(start.length, code.length - 2)
        val city = table.spelledWords(body, 2).singleOrNull() ?: return null
        if (city.length !in 2..6 || city.any { it !in '㐀'..'鿿' } ||
            table.spelledWords(body + "shi", 2).singleOrNull() != city + "市" ||
            full[body]?.any { it.word != city } == true || hidden(city)) return null
        val place = org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon.knownPlace(body)
        if (place != null && place != city) return null
        if (mixedWords(code, false, {}, { _, _ -> }).isNotEmpty()) return null
        return subject + city + "吗"
    }

    fun exactWords(code: String): List<String> = full[code]?.map { it.word }?.distinct().orEmpty()
    fun readingOf(word: String, code: String): String? =
        full[code]?.firstOrNull { it.word == word }?.reading

    data class Matches(val exact: List<String>, val abbreviated: List<String>, val alternatives: List<String>,
                       val priorityInitials: List<String> = emptyList(), val repeatedKey: String? = null, val contextual: Boolean = false,
                       val correction: String? = null, val gridOnly: List<String> = emptyList(),
                       val mixedCompletion: String? = null, val mixedPenultimate: String? = null,
                       val uniqueMixedReading: String? = null) {
        // A complete syllable also looks like an abbreviation (chan -> ch + an).
        // Preserve real homographs such as xian / xi an, but never fabricate a typo.
        // Only a complete multi-character spelling may displace a shorter prefix.
        fun wholePhrase(code: String): String? {
            if (code.length < 4 || code.any { it !in 'a'..'z' }) return null
            if (exact.isNotEmpty()) return exact.first().takeIf { it.length >= 3 }
            if (code.length > 6 || code.any { it in "aeiouv" }) return null
            return abbreviated.firstOrNull { it.length == code.length }
        }

        // The compact table omits most idioms. A unique four-character exact
        // match in SLX1 has stronger evidence than a typo or partial completion.
        fun withPackedWord(code: String, table: NineKeyFull?): Matches {
            if (table == null || code.length !in 7..24 || exact.isNotEmpty() ||
                abbreviated.isNotEmpty() || code.any { it !in 'a'..'z' }) return this
            val complete = table.spelledWords(code, 2)
            val word = if (complete.isEmpty()) {
                dailyQuestion(code, table) ?: return this
            } else {
                complete.singleOrNull()?.takeIf { it.length == 4 && it.all { c -> c in '㐀'..'鿿' } }
                    ?: return this
            }
            return Matches(listOf(word), emptyList(), alternatives - word, gridOnly = gridOnly)
        }

        // Require the same city in two independent full readings. Never turn
        // arbitrary homophones or partial place names into a sentence.
        private fun dailyQuestion(code: String, table: NineKeyFull): String? {
            if (!code.endsWith("ma")) return null
            val start = questionStart(code) ?: return null
            if (code.length < start.first.length + 5) return null
            val middle = code.substring(start.first.length, code.length - 2)
            val matches = table.spelledWords(middle, 16)
            val activity = if (start.second.endsWith("在")) matches.singleOrNull { it in questionActivities } else null
            if (activity != null) return start.second + activity + "吗"
            val cities = table.spelledWords(middle + "shi", 16).filter { it.endsWith("市") }
            if (cities.isEmpty()) return null
            val city = matches.singleOrNull { name ->
                name.length in 2..6 && name.all { it in '㐀'..'鿿' } && name + "市" in cities
            } ?: return null
            return start.second + city + "吗"
        }

        // Keep the selectable prefix, but let its verified whole reading consume the run first.
        fun prefixOnly(word: String?): Boolean = !contextual && NineKeyWholeWord.prefixOnly(word, exact)

        fun completePrefix(words: List<String>, partial: (String) -> Boolean = { false }): List<String> {
            if (contextual || exact.isEmpty()) return words
            val head = words.firstOrNull() ?: return words
            if (!prefixOnly(head)) return words
            val full = exact.firstOrNull { it.length > 1 && it.startsWith(head) && it in words && !partial(it) }
                ?: return words
            return words.toMutableList().apply { remove(full); add(0, full) }
        }

        /** Two explicitly prioritised alternatives for one consonant-only abbreviation. */
        fun initialPair(code: String): Pair<String, String>? {
            if (priorityInitials.size != 2 || code.length !in 4..6 || code.any { it !in 'a'..'z' || it in "aeiouv" } ||
                priorityInitials.any { it.length != code.length || it !in abbreviated }) return null
            return priorityInitials[0] to priorityInitials[1]
        }

        fun exactOnly(): Matches = if (exact.isEmpty()) NONE else Matches(exact, emptyList(), emptyList())

        fun inContext(previous: String?): Matches {
            if (previous.isNullOrBlank()) return this
            val choices = exact.ifEmpty { abbreviated }
            if (choices.size < 2) return this
            val preferred = ReadingContext.preferred(choices, previous) ?: return this
            val ordered = listOf(preferred) + (choices - preferred)
            return if (exact.isNotEmpty()) copy(exact = ordered, contextual = true)
            else copy(abbreviated = ordered, contextual = true)
        }
        fun withInitial(word: String?): Matches {
            if (word == null || exact.isNotEmpty()) return this
            return copy(abbreviated = listOf(word) + abbreviated.filterNot { it == word },
                priorityInitials = (priorityInitials + word).distinct())
        }

        fun excluding(blocked: Set<String>) = if (blocked.isEmpty()) this else Matches(
            exact.filterNot(blocked::contains), abbreviated.filterNot(blocked::contains), alternatives.filterNot(blocked::contains),
            priorityInitials.filterNot(blocked::contains), repeatedKey?.takeUnless(blocked::contains), contextual, correction?.takeUnless(blocked::contains), gridOnly.filterNot(blocked::contains),
            mixedCompletion?.takeUnless(blocked::contains), mixedPenultimate?.takeUnless { mixedCompletion in blocked },
            uniqueMixedReading?.takeUnless { abbreviated.singleOrNull() in blocked }
        )
        val words = (exact + abbreviated + alternatives).distinct()

        fun merge(original: List<String>, protectFirst: Boolean, preferMixed: Boolean = false): List<String> =
            ReadingMergePolicy.merge(this, original, protectFirst, preferMixed)
    }

    // Shared dictionary lookups only. Never cache editor text, personal choices or commit indices.
    private val recent = object : LinkedHashMap<String, Matches>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Matches>?) = size > 24
    }

    fun trimQueries() = synchronized(recent) { recent.clear() }

    fun lookup(code: String, correct: Boolean): Matches = lookup(code,CorrectionPolicy(correct,correct))

    fun lookup(code: String, policy: CorrectionPolicy): Matches {
        val correct = policy.active
        if (code.length !in 2..40) return NONE
        val key = "$code:${policy.near}:${policy.spelling}:${policy.mask}"
        synchronized(recent) { recent[key]?.let { return it } }
        val nine = code.first().isDigit()
        if (code.any { if (nine) it !in '2'..'9' else it !in 'a'..'z' }) return NONE
        val product = EnglishNames.mixed(code)
        val exact = if (product == null) SharedCandidateOrder.exact(exactWords(code), scores)
            else (exactWords(code).take(4) + product).distinct()
        // Preserve the original quota: an extra popular initialism must not evict
        // an existing place name or a less frequent mixed spelling from the pool.
        val priority = preferred[code].orEmpty().take(8)
        val available = short[code].orEmpty().take(when {
            nine && code.length == 2 -> 12
            nine && code.length == 3 -> 8
            else -> 6
        })
        val ranked = if (priority.isEmpty()) available else (priority + available).distinct()
        val base = if (nine && code.length in 3..8 && exact.size < 5)
            SharedCandidateOrder.reserveInitial(ranked, initialWords(code), 5 - exact.size, priority.size, scores)
        else ranked
        var partial: String? = null
        var ambiguous = false
        var penultimate: String? = null
        var matched: String? = null
        val extra = mixedWords(code, nine, { reading ->
            matched = if (matched == null || matched == reading) reading else ""
        }) { word, previous ->
            if (partial == null) {
                partial = word
                penultimate = previous
            } else if (partial != word) ambiguous = true
            else if (penultimate != previous) penultimate = null
        }
        val supplemented = SharedCandidateOrder.supplement(base, if (extra.size > 4) extra.subList(0, 4) else extra, scores)
        val abbreviated = if (nine && code.length in 4..6 && exact.size < 5)
            SharedCandidateOrder.numericAlternatives(supplemented, initialWords(code), scores,
                maxOf(priority.size, 2 - exact.size)) else supplemented
        // A digit represents several letters. Keep two extra weak matches at the tail only.
        val alternativeLimit = if (nine) 7 else 5
        val alternatives = linkedSetOf<String>()
        var correction: String? = null
        val repeatedKey = if (policy.spelling && !nine && exact.isEmpty() && code.length in 5..24) {
            val candidates = linkedSetOf<String>()
            for (i in 1..code.lastIndex) {
                if (code[i] != code[i - 1]) continue
                full[code.removeRange(i, i+1)]?.firstOrNull()?.word?.let { candidates.add(it) }
            }
            candidates.singleOrNull()?.also { if (it !in abbreviated) alternatives.add(it) }
        } else null
        if (code.length in 3..24 && (exact.isEmpty() || (nine && correct && code.length >= 5))) {
            val alphabet = if (nine) '2'..'9' else 'a'..'z'
            // An exact or abbreviated hit already has a slot. Never let a second reading
            // of the same word consume the limited budget for spelling alternatives.
            fun offer(key: String) {
                if (key.length <= code.length || !key.startsWith(code)) {
                    if (policy.blockedPair(code,key)) return
                }
                full[key]?.forEach {
                    if (it.word !in exact && it.word !in abbreviated) alternatives.add(it.word)
                }
            }
            // Long abbreviations can contain one mistaken initial (including a
            // polyphonic character). Only offer an unambiguous indexed spelling.
            if (policy.near && exact.isEmpty() && abbreviated.isEmpty() && code.length in 6..16 &&
                (nine || code.count { it in "aeiouv" } <= 2)) {
                val near = linkedSetOf<String>()
                val probe = code.toCharArray()
                for (i in probe.indices) {
                    for (letter in alphabet) {
                        if (letter == code[i]) continue
                        probe[i] = letter
                        short[probe.concatToString()]?.filterTo(near) { it.length >= 5 && it.length >= code.length - 2 }
                    }
                    probe[i] = code[i]
                    if (near.size > 1) break
                }
                near.singleOrNull()?.let(alternatives::add)
            }
            // A unique edit of the whole reading is stronger evidence than prefix completion.
            // Probe only a bounded set of internal omissions, never the ambiguous digit keypad.
            if (!nine && policy.spelling && code.length in 5..14 && abbreviated.isEmpty()) {
                val hits = linkedSetOf<String>()
                fun probeFull(candidate: String) {
                    if (policy.blockedPair(code,candidate)) return
                    full[candidate]?.firstOrNull()?.word?.let { hits.add(it) }
                }
                for (i in 0 until code.lastIndex) {
                    if (code[i] != code[i + 1]) {
                        probeFull(code.take(i) + code[i+1] + code[i] + code.drop(i+2))
                    }
                }
                if (hits.isEmpty()) {
                    for (i in 1 until code.length) {
                        val left = code.take(i)
                        val right = code.drop(i)
                        for (letter in "aeiouvngh") probeFull(left + letter + right)
                        if (hits.size > 1) break
                    }
                }
                // An extra initial before a whole phrase or a stray nasal coda
                // used to wait behind an already full correction quota. Admit only
                // unambiguous dictionary readings, keeping explicit fuzzy choices.
                if (hits.isEmpty() && repeatedKey == null && code.length >= 6) {
                    if (code[0] !in "aeiouv" && code[1] !in "aeiouv" &&
                        !(code[0] in "zcs" && code[1] == 'h')) {
                        full[code.drop(1)]?.singleOrNull()?.word?.takeIf { it.length >= 3 }?.let(hits::add)
                    }
                    for (i in 2 until code.lastIndex) {
                        if (code[i] != 'g' || code[i - 1] != 'n' || code[i + 1] in "aeiouv") continue
                        val shorter = code.removeRange(i, i + 1)
                        if (!policy.blockedPair(code, shorter)) {
                            full[shorter]?.singleOrNull()?.word?.let(hits::add)
                        }
                    }
                }
                correction = repeatedKey ?: hits.singleOrNull()
                correction?.let { alternatives.add(it) }
            }
            // One remaining letter is completion, independent of the typo preference.
            if (exact.isEmpty()) for (letter in alphabet) offer(code + letter)
            if (correct && code.length >= 4) {
                // Prefer a local transposition to arbitrary substitutions. Probe the whole
                // code in each tier before truncating, independent of the typo position.
                val probe = code.toCharArray()
                if (policy.spelling) for (i in 0 until probe.lastIndex) {
                    if (code[i] == code[i + 1]) continue
                    probe[i] = code[i + 1]
                    probe[i + 1] = code[i]
                    offer(probe.concatToString())
                    probe[i] = code[i]
                    probe[i + 1] = code[i + 1]
                }
                // A single swap in a long run has stronger evidence than a decoder
                // splice. Require a unique dictionary phrase with a frequency signal.
                if (nine && code.length in 7..16 && exact.isEmpty() && abbreviated.isEmpty() && correction == null) {
                    correction = alternatives.take(alternativeLimit).singleOrNull { word ->
                        (scores[word] ?: 0) >= 100 && (0 until code.lastIndex).any { offset ->
                            if (code[offset] == code[offset + 1]) false else {
                                val swapped = code.take(offset) + code[offset + 1] + code[offset] + code.drop(offset + 2)
                                full[swapped]?.any { it.word == word } == true
                            }
                        }
                    }
                }
                // Missing digits can spell another valid word. Reserve a bounded set
                // of distinct insertions before a crowded substitution tier fills up.
                if (policy.spelling && nine && alternatives.size < alternativeLimit) {
                    val limit = minOf(alternativeLimit, alternatives.size + 3)
                    gaps@ for (i in code.indices) {
                        val prefix = code.take(i)
                        val suffix = code.drop(i)
                        for (digit in alphabet) {
                            if (i > 0 && digit == code[i - 1]) continue
                            val bucket = full[prefix + digit + suffix] ?: continue
                            bucket.firstOrNull {
                                it.word !in exact && it.word !in abbreviated && it.word !in alternatives
                            }?.let { alternatives.add(it.word) }
                            if (alternatives.size >= limit) break@gaps
                        }
                    }
                }
                val neighbors = if (nine) DIGIT_NEIGHBORS else LETTER_NEIGHBORS
                // Transposition confidence has already been decided. A full tail can
                // no longer change, so avoid constructing discarded probe strings.
                if (policy.near) for (i in probe.indices) {
                    if (alternatives.size >= alternativeLimit) break
                    for (letter in neighbors[code[i]].orEmpty()) {
                        probe[i] = letter
                        offer(probe.concatToString())
                    }
                    probe[i] = code[i]
                }
                if (policy.spelling) for (i in code.indices) {
                    if (alternatives.size >= alternativeLimit) break
                    val prefix = code.take(i)
                    val suffix = code.substring(i + 1)
                    if (i == 0 || code[i - 1] != code[i]) offer(prefix + suffix)
                    val nearby = neighbors[code[i]].orEmpty()
                    for (letter in alphabet) {
                        if (policy.near && letter != code[i] && letter !in nearby) {
                            probe[i] = letter
                            offer(probe.concatToString())
                        }
                        if (i == 0 || letter != code[i - 1]) offer(prefix + letter + code[i] + suffix)
                    }
                    probe[i] = code[i]
                }
            }
        }
        if (policy.near && policy.spelling && code.length > 24 && exact.isEmpty() && abbreviated.isEmpty()) {
            val key = longReadings.uniqueMatch(code, if (nine) LONG_DIGIT_NEIGHBORS else LETTER_NEIGHBORS)
            if (key != null) full[key]?.forEach { alternatives.add(it.word) }
        }
        val gridOnly = if (nine && policy.near && policy.spelling && code.length in 5..8) {
            NumericOverflow.collect(code, extra.drop(4), exact + abbreviated,
                DIGIT_NEIGHBORS) { key, emit -> full[key]?.take(4)?.forEach { emit(it.word) } }
        } else if (!nine && policy.spelling && exact.isNotEmpty() && code.length in 5..10) {
            // Preserve the exact reading. A missing onset or nasal coda can also
            // form another valid query. Reserve only secondary, attested readings.
            val tail = ArrayList<String>(4)
            for (at in 1 until code.length) {
                if (code[at] !in "aeiouv" && code[at - 1] !in "aeiouv") continue
                val left = code.take(at)
                val right = code.drop(at)
                for (letter in "nghbpmfdltzcsjqxrwky") {
                    if (letter == code[at - 1]) continue
                    if (policy.blockedPair(code,left + letter + right)) continue
                    val word = full[left + letter + right]?.firstOrNull()?.word ?: continue
                    if (word !in exact && word !in abbreviated && word !in tail) tail.add(word)
                }
            }
            tail.sortedByDescending { scores[it] ?: 0 }.take(4)
        } else extra.drop(4)
        val unique = if (!ambiguous && exact.isEmpty() && extra.isEmpty() && base.isEmpty() &&
            code !in continuations) partial else null
        val hits = Matches(exact, abbreviated, alternatives.take(alternativeLimit), priority, repeatedKey,
            correction = correction, gridOnly = gridOnly,
            mixedCompletion = unique, mixedPenultimate = if (unique != null) penultimate else null,
            uniqueMixedReading = matched?.takeIf { it.isNotEmpty() && code.length >= 7 &&
                exact.isEmpty() && base.isEmpty() && extra.size == 1 && extra.first().length in 4..8 &&
                abbreviated == extra && code !in continuations })
        synchronized(recent) { recent[key] = hits }
        return hits
    }

    companion object {
        private fun neighbors(vararg rows: String): Map<Char, String> = buildMap {
            for (row in rows) for (i in row.indices) {
                put(row[i], buildString {
                    if (i > 0) append(row[i - 1])
                    if (i < row.lastIndex) append(row[i + 1])
                })
            }
        }
        private val DIGIT_NEIGHBORS = neighbors("23", "456", "789").mapValues { (digit, horizontal) ->
            // Preserve horizontal order, then the keys directly above and below.
            buildString {
                append(horizontal)
                if (digit >= '5') append(digit - 3)
                if (digit <= '6') append(digit + 3)
            }
        }
        // At 25+ digits allow a single wrong key anywhere, only when unique.
        private val LONG_DIGIT_NEIGHBORS = DIGIT_NEIGHBORS.mapValues { "23456789" }
        private val LETTER_NEIGHBORS = neighbors("qwertyuiop", "asdfghjkl", "zxcvbnm")

        private val questionStarts = listOf(
            "nimenzai" to "你们在", "nizai" to "你在", "ninhaizai" to "您还在",
            "nihaizai" to "你还在", "ninzai" to "您在", "nixianzaizai" to "你现在在",
            "niquguo" to "你去过", "ninquguo" to "您去过", "nimenquguo" to "你们去过",
            "nizhuzai" to "你住在", "ninzhuzai" to "您住在"
        )

        fun questionStart(code: String): Pair<String, String>? =
            if (!code.endsWith("ma")) null else questionStarts.firstOrNull { code.startsWith(it.first) }

        // Only verbs with an attested full reading may fill the ongoing-action slot.
        private val questionActivities = setOf("上班", "加班", "开会", "上课", "听课", "吃饭", "睡觉",
            "开车", "做饭", "看书", "学习", "工作", "跑步", "打字", "打球", "排队", "等车", "出差")

        val NONE = Matches(emptyList(), emptyList(), emptyList())
        // A tiny, synchronous seed avoids publishing a one-character prefix while
        // the full shared index loads. Tests cross-check each pair against the APK.
        internal val startupReadings = listOf(
            "好的不急\thao'de'bu'ji", "搞什么\tgao'shen'me", "游戏\tyou'xi", "哟西\tyo'xi",
            "满意\tman'yi", "你好\tni'hao", "夸克\tkua'ke", "我的\two'de",
            "可以\tke'yi", "今天晚上\tjin'tian'wan'shang", "我不知道\two'bu'zhi'dao",
            "中国\tzhong'guo", "世界\tshi'jie", "浙江\tzhe'jiang", "先别着急\txian'bie'zhao'ji",
            "可不可以\tke'bu'ke'yi", "我丢\two'diu", "我知道\two'zhi'dao", "谢谢\txie'xie"
        )
        private val nameCategories = setOf("机构简称","地名","人名","高校简称","零售品牌")
        private val pairCategories = setOf("日常词语", "游戏术语", "人名", "品牌", "常用词简拼")
        @Volatile var current = build(startupReadings.asSequence())
            private set

        private const val KEYS = "22233344455566677778889999"
        private fun digits(text: String) = buildString(text.length) {
            for (letter in text) append(KEYS[letter - 'a'])
        }

        internal fun build(rows: Sequence<String>, priorities: List<String> = emptyList(),
                           frequencies: Map<String, Int> = emptyMap()) = CommonReadings(frequencies).apply {
            val priority = priorities.withIndex().associate { it.value to it.index }
            for (line in rows) {
                val parts = line.split('\t')
                val offset = if (parts.first().toIntOrNull() != null) 1 else 0
                if (parts.size < offset + 2) continue
                val word = parts[offset]
                add(word, parts[offset + 1], priority)
                val category = parts.getOrNull(offset + 2)
                if (category in nameCategories) namedEntities.add(word)
                val categories = category?.split(',').orEmpty()
                if (word.length == 2 && categories.any {
                    it.startsWith("文学·") || it == "人名" || it == "外文人名"
                }) secondaryNames.add(word)
                if (word.length == 2 && categories.any { it in pairCategories }) verifiedPairs.add(word)
                if (word.isNotEmpty() && "日常交流" in categories) {
                    val head = word.take(1)
                    conversationStarts[head] = (conversationStarts[head] ?: 0) + 1
                }
            }
            longPairs.values.forEach { bucket -> bucket.sortByDescending { scores[it.word] ?: 0 } }
            balanceMixed()
            prepareTail()
            externalInitials = priorities.filterNot(longInitials::containsKey)
        }

        fun install(context: Context) {
            val priorities = try {
                context.assets.open("ninekey/initials-priority.txt").bufferedReader().use { it.readLines() }
            } catch (error: java.io.IOException) {
                timber.log.Timber.w(error, "Missing nine-key initials priorities")
                emptyList()
            }
            val source = SeeseaLexicon.load(context)
            current = build(source.rows.asSequence(), priorities, source.scores)
            AdaptiveCorrection.install(source.rows)
        }
    }
}
