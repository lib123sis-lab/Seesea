// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CommonReadings

/** Preserve the engine's prefix tickets, but consume the whole input for spelling corrections. */
internal object ReadingPresentation {
    // A single valid syllable cannot spell a longer-than-code Han phrase.
    // Keep the displaced ticket available after the actual syllable choices.
    fun deferOverlongGuess(code: String, words: Array<String>, tickets: IntArray,
                           protected: (String) -> Boolean, exact: (String) -> List<String>?) {
        if (code.length !in 2..6 || words.size < 2 || words.size != tickets.size ||
            words[0].length <= code.length || !code.all { it in 'a'..'z' } ||
            !words[0].all { it in '㐀'..'鿿' } || protected(words[0])) return
        val chars = exact(code) ?: return
        if (words[1] !in chars) return
        var end = 1
        while (end < words.size && end < 6 && words[end] in chars && !protected(words[end])) end++
        val head = words[0]
        val ticket = tickets[0]
        words.copyInto(words, 0, 1, end)
        tickets.copyInto(tickets, 0, 1, end)
        words[end - 1] = head
        tickets[end - 1] = ticket
    }

    fun supplement(tail: List<String>, overflow: List<String>, shown: Array<String>, hidden: (String) -> Boolean): List<String> {
        val seen = shown.toHashSet()
        val result = ArrayList<String>(32)
        for (source in listOf(tail, overflow)) for (word in source) {
            if (seen.add(word) && !hidden(word)) result.add(word)
            if (result.size == 32) return result
        }
        return result
    }

    // A generated reading can be identical after removing syllable boundaries.
    // In particular, wo xi hu an must not crowd out prefixes of wo xi huan.
    fun deferAssembly(nativeLength: Int, generatedLength: Int): Boolean =
        nativeLength >= 5 || (nativeLength in 3..4 && generatedLength > nativeLength)

    // A native four-character sentence may be a plausible free phrase. Keep that choice
    // but reserve one visible alternative for a unique full-spelling dictionary match.
    fun backupFor(code: String, head: String?, tail: List<String>): String? {
        if (code.length < 6 || head?.length != 4 || head in tail) return null
        // A song title can only move an existing ticket. It never generates a new candidate.
        return fourCharacterBackup(head, tail)
            ?: org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon.knownTitle(code)
    }

    // A full-table idiom is attested even if the smaller daily index lacks it.
    // Never break a homophone tie or treat a two-letter abbreviation as proof.
    fun withFullReading(exact: List<String>, full: List<String>, code: String): List<String> =
        if (exact.isEmpty() && code.length >= 6 && full.singleOrNull()?.length == 4) full else exact

    fun fourCharacterBackup(head: String?, exact: List<String>): String? {
        if (head == null || head.length != 4 || !head.all { it in '㐀'..'鿿' } || head in exact) return null
        return exact.singleOrNull { it.length == 4 && it.all { ch -> ch in '㐀'..'鿿' } }
    }

    fun reserveBackup(word: String, words: Array<String>, tickets: IntArray, protected: (String) -> Boolean) {
        val from = words.indexOf(word)
        if (from <= 1 || words.size != tickets.size || (0 until from).any { protected(words[it]) }) return
        val ticket = tickets[from]
        words.copyInto(words, 2, 1, from)
        tickets.copyInto(tickets, 2, 1, from)
        words[1] = word
        tickets[1] = ticket
    }

    fun merge(
        matches: CommonReadings.Matches, original: List<String>, positions: Map<String, Int>,
        tickets: IntArray, base: Int, protectFirst: Boolean, validSyllable: Boolean, code: String = "",
        partialLeader: String? = null, allowCorrection: Boolean = false, secondary: String? = null
    ): Pair<Array<String>, IntArray> {
        val pool = matches.merge(original, protectFirst)
        val merged = if (protectFirst || validSyllable || code.isEmpty()) pool.toMutableList()
            else matches.completePrefix(pool).toMutableList()
        // A high-confidence application initialism only breaks an ambiguous
        // consonant-initial tie. Never supersede full readings or personal choices.
        val app = matches.priorityInitials.firstOrNull().takeUnless { matches.contextual }
        if (!protectFirst && code.length in 3..8 && code.all { it in 'a'..'z' } &&
            app != null && matches.exact.isEmpty() && app in matches.abbreviated && merged.remove(app)
        ) merged.add(0, app)
        if (!protectFirst && partialLeader != null && partialLeader in matches.abbreviated &&
            matches.exact.isEmpty() && merged.remove(partialLeader)
        ) merged.add(0, partialLeader)
        if (!protectFirst && matches.exact.isEmpty() &&
            (code.length >= 5 || (code.length == 4 && original.firstOrNull()?.length == 1)) &&
            code.all { it in 'a'..'z' && it !in "aeiouv" }) {
            val phrase = matches.abbreviated.singleOrNull()
            if (phrase != null && phrase.length == code.length && merged.remove(phrase)) merged.add(0, phrase)
        }
        // A bare initialism often yields a dangling particle followed by a place
        // (dtz -> 的台州). A complete indexed phrase is stronger in an empty context.
        if (!protectFirst && matches.exact.isEmpty() && code.length in 3..6 &&
            code.all { it in 'a'..'z' && it !in "aeiouv" } &&
            original.firstOrNull()?.startsWith("的") == true && original.first() !in matches.abbreviated
        ) {
            matches.abbreviated.firstOrNull { it.length == code.length && !it.startsWith("的") }
                ?.let { if (merged.remove(it)) merged.add(0, it) }
        }
        val repeat = matches.repeatedKey
        if (repeat != null && !protectFirst && !validSyllable && matches.exact.isEmpty() &&
            matches.abbreviated.isEmpty() && merged.remove(repeat)
        ) {
            merged.add(minOf(1, merged.size), repeat)
        }
        if (!protectFirst && code.isNotEmpty()) {
            if (!validSyllable && matches.exact.isEmpty() && matches.abbreviated.isEmpty()) {
                // If different guesses append a single character to the same indexed
                // spelling alternative, prefer the attested stem over guessing a suffix.
                val head = original.firstOrNull()
                val stem = if (allowCorrection && code.length in 5..14 && head != null && head.length >= 3)
                    head.dropLast(1).takeIf { word ->
                        word in matches.alternatives && original.asSequence().drop(1).take(4).any {
                            it.length == head.length && it != head && it.startsWith(word)
                        }
                    } else null
                (matches.correction ?: stem)?.let { if (merged.remove(it)) merged.add(0, it) }
            }
            // Keep a literal manually selectable, but reserve the first slots for words.
            if (merged.size > 2 && merged.first() != code && merged.remove(code)) merged.add(code)
        }
        // A guessed homophone attached to the same question ending must not
        // crowd out selectable prefixes of the attested question.
        val question = matches.exact.singleOrNull()
        if (!protectFirst && question != null && question.length >= 3 && question.endsWith("什么") &&
            merged.firstOrNull() == question) {
            val guesses = merged.filter { it != question && it.length == question.length &&
                it.endsWith("什么") && it !in matches.words }
            if (guesses.isNotEmpty()) {
                merged.removeAll(guesses.toSet())
                merged.addAll(guesses)
            }
        }
        // A third-syllable suggestion is optional. Preserve the user's literal/native lead.
        if (!protectFirst && secondary != null && secondary in matches.abbreviated &&
            matches.exact.isEmpty() && merged.isNotEmpty()) {
            val lead = original.firstOrNull()
            if (lead != null && merged.first() == secondary && lead != secondary && merged.remove(lead))
                merged.add(0, lead)
            if (merged.first() != secondary && merged.remove(secondary)) merged.add(1, secondary)
        }
        // An unfinished yo/ya/ma should not turn a phrase into an interjection.
        if (!protectFirst && secondary != null && merged.getOrNull(1) == secondary &&
            merged.first().length > 1 && merged.first().last() in "哟呀呦嘛" &&
            listOf("yo", "ya", "ma").any { code.endsWith(it) }) {
            val fragment = merged.first()
            val prefix = fragment.dropLast(1)
            // Keep a native partial-selection ticket ahead of the proposed completion.
            // Do not synthesize a prefix, which would consume the rest of the input.
            if (prefix in original && prefix in merged) {
                merged.remove(fragment)
                merged.remove(prefix)
                merged.add(0, prefix)
            } else merged.add(0, merged.removeAt(1))
        }
        // Keep complete three-initial readings together before a native fragment.
        // Resolve the tickets below, after placement, to preserve selection semantics.
        if (!protectFirst && code.length == 3 && code.none { it in "aeiouv" } &&
            matches.exact.isEmpty() && merged.size >= 3 && merged.first() in matches.abbreviated &&
            merged[1] !in matches.abbreviated &&
            org.fcitx.fcitx5.android.input.candidates.incompleteInitial(merged[1])) {
            val next = (2 until minOf(merged.size, 8)).firstOrNull {
                merged[it].length == 3 && merged[it] in matches.abbreviated
            }
            if (next != null) merged.add(1, merged.removeAt(next))
        }
        val replacements = HashMap<String, Int>()
        matches.words.forEachIndexed { slot, word ->
            if (word !in positions || word !in matches.exact) replacements[word] = base - slot
        }
        val indices = IntArray(merged.size) { i ->
            val word = merged[i]
            replacements[word] ?: tickets[positions.getValue(word)]
        }
        return merged.toTypedArray() to indices
    }

    /** Move selectable native prefixes, keeping each ticket with its original text. */
    fun preferUsableBackups(
        words: Array<String>, ids: IntArray, verified: Collection<String>, generated: IntRange,
        protected: (String) -> Boolean, matchesFirst: (String) -> Boolean
    ) {
        if (words.size < 3 || words.size != ids.size || words[0].length !in 3..10) return
        val leader = words[0]
        val confirmed = leader in verified
        if (!confirmed && (ids[0] !in generated || leader.length != 4)) return
        val end = minOf(words.size, 24)
        fun native(i: Int) = ids[i] >= 0 || ids[i] in nativeAlternativeIndices
        // With a complete classifier available, a third character can cut
        // the following noun in half (一个部落 → 一个部). Keep it further back.
        val classifier = confirmed && leader.length == 4 &&
            org.fcitx.fcitx5.android.input.candidates.startsWithClassifier(leader) &&
            words[1] == leader.take(2)
        for (slot in 1..2) {
            val text = words[slot]
            if (protected(text)) return
            val cut = classifier && slot == 2 && text.length == 3 && leader.startsWith(text)
            val alternative = confirmed && leader.length == 3 && text.length == 3 &&
                ids[slot] in (COMMON_INDEX_BASE - 51)..COMMON_INDEX_BASE
            if (text in verified || (!cut && leader.startsWith(text)) || text.length <= 1 ||
                !text.all { it in '㐀'..'鿿' } ||
                (ids[slot] < 0 && !alternative && ids[slot] !in generated && ids[slot] !in nativeAlternativeIndices)) continue
            val range = slot + 1 until end
            val from = range.firstOrNull { i ->
                !cut && native(i) && words[i].length in 2 until leader.length && leader.startsWith(words[i])
            } ?: range.firstOrNull { i ->
                native(i) && words[i].length == 1 && (leader.startsWith(words[i]) ||
                    (slot == 1 && confirmed && matchesFirst(words[i])))
            } ?: range.firstOrNull { i ->
                confirmed && native(i) && words[i].length == 1 && matchesFirst(words[i])
            } ?: return
            if ((slot + 1..from).any { protected(words[it]) }) return
            val word = words[from]
            val ticket = ids[from]
            words.copyInto(words, slot + 1, slot, from)
            ids.copyInto(ids, slot + 1, slot, from)
            words[slot] = word
            ids[slot] = ticket
        }
    }

    fun preferMatchingPrefixes(
        code: String, words: Array<String>, tickets: IntArray,
        reading: (String) -> String?, protected: (String) -> Boolean,
        assemblies: IntRange = IntRange.EMPTY, verified: List<String> = emptyList(),
    ) {
        if (words.size < 3 || words.size != tickets.size || code.length !in 6..24) return
        val head = words[0]
        if (head.length !in 3..6 ||
            !head.all { it in '㐀'..'鿿' } || !code.all { it in 'a'..'z' } ||
            (head !in verified && reading(head) != code)
        ) return
        var slot = 1
        // Prefer literal prefixes, then other native readings with a valid remaining
        // suffix. The engine's first page may not contain the literal prefix at all.
        val last = minOf(words.size, 32)
        fun moveToSlot(from: Int) {
            // Never shift a pinned word between the target slot and the source.
            if ((slot + 1..from).any { protected(words[it]) }) return
            val text = words[from]
            val ticket = tickets[from]
            words.copyInto(words, slot + 1, slot, from)
            tickets.copyInto(tickets, slot + 1, slot, from)
            words[slot] = text
            tickets[slot] = ticket
            slot++
        }
        fun canDisplace(): Boolean {
            val word = words[slot]
            return (tickets[slot] >= 0 || tickets[slot] in assemblies) &&
                word.all { it in '㐀'..'鿿' } && !protected(word)
        }
        fun matchesBoundary(index: Int, sameInitial: Boolean): Boolean {
            val alt = words[index]
            if (tickets[index] < 0 || alt.length !in 1 until head.length ||
                (sameInitial && alt.first() != head.first()) || !alt.all { it in '㐀'..'鿿' }
            ) return false
            val prefix = reading(alt) ?: return false
            return prefix.isNotEmpty() && prefix.length < code.length && code.startsWith(prefix) &&
                prefix == reading(head.take(alt.length))
        }
        fun replaceable() = words[slot].length > head.length && canDisplace()
        // Two competing whole-sentence guesses can fill the rest of a narrow strip.
        // Offer native prefix tickets only when the lexicon confirms a single leader.
        fun assemblyAt(index: Int) = tickets[index] >= 0 || tickets[index] in assemblies ||
            tickets[index] in nativeAlternativeIndices
        if (head.length == 4 && verified.singleOrNull() == head &&
            (1..2).all { words[it].length == head.length && assemblyAt(it) && !protected(words[it]) }
        ) {
            while (slot <= 2 && assemblyAt(slot) && !protected(words[slot])) {
                val from = (slot + 1 until last).firstOrNull {
                    tickets[it] >= 0 && words[it].length in 1..3 && head.startsWith(words[it])
                } ?: (slot + 1 until last).firstOrNull { matchesBoundary(it, sameInitial = true) }
                    ?: break
                val before = slot
                moveToSlot(from)
                if (slot == before) break
            }
            if (slot > 1) return
        }
        // The native first page can end before the literal stem appears. Use
        // only selectable matches with the same leading character and syllable
        // boundary. Do not synthesize a prefix that would consume the suffix.
        if (words[1].length <= head.length) {
            while (slot <= 2 && slot < last - 1) {
                val displaced = words[slot]
                if (head.startsWith(displaced)) {
                    slot++
                    continue
                }
                if (!canDisplace()) return
                val spelling = reading(displaced) ?: return
                if (code.startsWith(spelling)) return
                val sources = slot + 1 until last
                val from = sources.firstOrNull {
                    tickets[it] >= 0 && words[it].length in 1 until head.length &&
                        head.startsWith(words[it]) && (displaced.length < head.length || words[it].length > 1)
                } ?: sources.firstOrNull { matchesBoundary(it, sameInitial = true) }
                    ?: sources.firstOrNull {
                        slot == 2 && it < 12 && matchesBoundary(it, sameInitial = false)
                    } ?: return
                val before = slot
                moveToSlot(from)
                if (slot == before) return
            }
            return
        }
        for (length in head.lastIndex downTo 1) {
            if (!replaceable()) return
            val from = (slot + 1 until last).firstOrNull {
                tickets[it] >= 0 && words[it].length == length && head.startsWith(words[it])
            } ?: continue
            moveToSlot(from)
            if (slot > 2) return
        }
        if (!replaceable()) return
        val from = (slot + 1 until minOf(last, 12)).firstOrNull {
            matchesBoundary(it, sameInitial = false)
        }
        if (from != null) {
            moveToSlot(from)
        }
    }

    /** Final pass after native completions, asynchronous corrections and learned moves.
     * Keep original tickets, explicit choices and genuine compound readings (xi an). */
    fun literalSyllable(
        code: String, words: Array<String>, tickets: IntArray, exact: List<String>,
        chars: List<String>, whole: Boolean,
        protected: (String, Int) -> Boolean, reading: (String) -> String?
    ): Pair<Array<String>, IntArray> {
        if (words.size != tickets.size || words.none { it.length == 1 && it in chars })
            return words to tickets
        val kept = words.indices.filter { i ->
            val word = words[i]
            when {
                word.isEmpty() || word.any { it !in '㐀'..'鿿' } || word in exact -> true
                word.length == 1 -> word in chars || protected(word, tickets[i])
                !whole -> true
                else -> protected(word, tickets[i]) || reading(word) == code
            }
        }
        if (kept.size == words.size) return words to tickets
        return Array(kept.size) { words[kept[it]] } to IntArray(kept.size) { tickets[kept[it]] }
    }
    /** Lift only selectable native homophones and first-syllable characters. */
    fun twoSyllableChoices(
        words: Array<String>, tickets: IntArray, exact: Collection<String>,
        starts: List<String>, ends: List<String>, code: String,
        favorite: (String) -> Boolean, reading: (String) -> String?, guessed: (Int) -> Boolean
    ): List<String> {
        val kept = ArrayList<String>(words.size)
        val singles = ArrayList<String>(3)
        val pairs = ArrayList<String>(3)
        for (index in words.indices) {
            val word = words[index]
            val ticket = tickets[index]
            val pair = word.length == 2 && word.all { it in '一'..'鿿' }
            val matches = pair && word[0].toString() in starts && word[1].toString() in ends
            if (pair && word !in exact && !favorite(word)) {
                if (guessed(ticket)) continue
                if (!matches && starts.isNotEmpty() && ends.isNotEmpty() &&
                    reading(word)?.let { it != code } == true) continue
            }
            if (ticket >= 0) {
                if (matches && pairs.size < 3 && (kept.isNotEmpty() || word !in exact)) pairs.add(word)
                if (singles.size < 3 && word.length == 1 && word in starts) singles.add(word)
            }
            kept.add(word)
        }
        val head = kept.firstOrNull()?.takeIf { it in exact }
        return listOfNotNull(head) + pairs + singles +
            kept.filterNot { it == head || it in singles || it in pairs }
    }
}
