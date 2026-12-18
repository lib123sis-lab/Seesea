// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates.Chip

/** Every partial choice carries its own exact span. Never infer consumption from a homophone. */
internal object NineKeyPrefixChoices {
    fun chips(
        digits: String,
        reading: String?,
        leader: String?,
        hidden: Set<String>,
        reserved: Set<String>,
        characters: (String) -> List<String>?,
        exact: (String) -> List<String>,
    ): List<Chip> {
        if (digits.length < 3) return emptyList()
        val parts = NineKeyPreviewText.exactSegmentation(digits, reading)?.syllables
            ?.takeIf { it.size > 1 } ?: return emptyList()
        val first = parts.first()
        val letters = characters(first) ?: return emptyList()
        val result = ArrayList<Chip>(12)
        fun offer(word: String, code: String) {
            if (word !in hidden && word !in reserved && result.none { it.word == word }) {
                result.add(Chip(word, 0, code, digits.drop(code.length), "rule"))
            }
        }
        for (count in minOf(parts.size - 1, 3) downTo 2) {
            val code = digits.take(parts.take(count).sumOf { it.length })
            val prefix = leader?.takeIf { it.length == parts.size }?.take(count)
            val entries = exact(code)
            if (prefix != null && prefix in entries) offer(prefix, code)
            for (word in entries) {
                if (result.size >= 3) break
                if (word.length == count) offer(word, code)
            }
        }
        val code = digits.take(first.length)
        leader?.takeIf { it.length == parts.size }?.take(1)?.takeIf { it in letters }?.let { offer(it, code) }
        for (word in letters) {
            if (result.size >= 12) break
            offer(word, code)
        }
        return result
    }

    /** An undecoded run can still commit its first valid syllable without losing the tail. */
    fun undecoded(
        digits: String, syllables: NineKeySyllables, hidden: Set<String>, reserved: Set<String>,
        characters: (String) -> List<String>?
    ): List<Chip> {
        for (end in minOf(syllables.maxCodeLength(), digits.length - 1) downTo 2) {
            val code = digits.take(end)
            val choices = syllables.entries(code).asSequence().sortedByDescending { it.frequency }
                .flatMap { characters(it.syllable).orEmpty().asSequence().take(4) }
                .filter { it !in hidden && it !in reserved }.distinct().take(8)
                .map { Chip(it, 0, code, digits.drop(end), "rule") }.toList()
            if (choices.isNotEmpty()) return choices
        }
        return emptyList()
    }

    /** For a partial or mistyped tail, only the validated leading syllable can be consumed. */
    fun partial(
        digits: String, leader: String?, syllables: NineKeySyllables,
        hidden: Set<String>, reserved: Set<String>, characters: (String) -> List<String>?
    ): List<Chip> {
        if (digits.length < 3 || leader.isNullOrEmpty()) return emptyList()
        val head = leader.take(1)
        for (end in minOf(syllables.maxCodeLength(), digits.length - 1) downTo 2) {
            val code = digits.take(end)
            for (entry in syllables.entries(code)) {
                val chars = characters(entry.syllable) ?: continue
                if (head !in chars) continue
                val remaining = digits.drop(end)
                return (sequenceOf(head) + chars.asSequence()).distinct()
                    .filter { it !in hidden && it !in reserved }.take(8)
                    .map { Chip(it, 0, code, remaining, "rule") }.toList()
            }
        }
        return emptyList()
    }

    /** Prevent the single-character and segment passes from burying whole-code alternatives. */
    fun reserve(
        words: List<String>, common: CommonReadings.Matches, single: Boolean,
        previousLeader: String? = null, alternateCount: Int = 0, digitCount: Int = 0
    ): List<String> {
        if (words.isEmpty() || (common.abbreviated.isEmpty() && common.alternatives.isEmpty())) return words
        val headSize = when {
            single -> 5
            common.exact.isNotEmpty() -> maxOf(4, common.exact.size)
            else -> 1
        }
        val head = words.take(headSize)
        val result = LinkedHashSet<String>()
        // Reattaching after the expanded page may change the native tie-break.
        // Keep an already visible abbreviation only within this same live run.
        if (!single && common.exact.isEmpty() && previousLeader != null &&
            previousLeader in common.abbreviated && words.first() in common.abbreviated &&
            previousLeader in words) {
            result.add(previousLeader)
        }
        // A complete syllable keeps its first two characters. Let one familiar
        // initialism share the remaining strip without displacing an exact phrase.
        // In a dense syllable bucket, do not introduce an unconfirmed shortcut
        // ahead of the primary characters. Only move a choice already in the run.
        val preserveStrip = (alternateCount > 8 && common.priorityInitials.firstOrNull() !in words) ||
            words.getOrNull(4)?.singleOrNull()?.let { it in "啊呀吗吧呢嘛啦哦嗯哈哎哇诶呗哟" } == true
        if (single && !preserveStrip && common.exact.isEmpty() && common.priorityInitials.isNotEmpty()) {
            result.addAll(words.take(2))
            result.add(common.priorityInitials.first())
            // A second frequent initialism must already belong to this filtered digit bucket.
            common.priorityInitials.drop(1).firstOrNull {
                it in common.abbreviated && it.length == 2
            }?.let(result::add)
        }
        result.addAll(head)
        if (common.exact.isEmpty() && !single) {
            // Full initialisms and mixed readings consume the actual digits. A nearby
            // spelling consumes different digits; keep it reachable after those choices.
            if (digitCount >= 3) {
                for (word in common.abbreviated) {
                    if (result.size >= 3) break
                    if (word.length == digitCount) result.add(word)
                }
            }
            if (result.size < 3) common.abbreviated.firstOrNull { it !in result }?.let(result::add)
            if (result.size < 3) common.alternatives.firstOrNull { it !in result }?.let(result::add)
        }
        result.addAll(words.take(6))
        // One competing syllable contributes at most eight distinct characters.
        // With multiple competing readings keep room for the primary syllable too.
        if (single) {
            val crowded = alternateCount > 8
            result.addAll(common.abbreviated.take(if (crowded) 2 else 10))
            result.addAll(words.take(if (crowded) 22 else 15))
        }
        result.addAll(common.abbreviated)
        result.addAll(common.alternatives.take(if (single) 1 else 4))
        result.addAll(words)
        return result.toList()
    }

    /** Each initial consumes exactly one digit. Only expose independently attested
     * subphrases of the winner, plus its first character. Leave at least two
     * initials so the tail can be carried without guessing a single syllable. */
    fun initialChips(
        digits: String, leader: String, index: CommonReadings,
        characters: (String) -> List<String>? = { null }
    ): List<Chip> {
        if (digits.length !in 3..8 || leader.length != digits.length) return emptyList()
        val heads = index.initialsOf(leader, digits) ?: return emptyList()
        return buildList {
            for (size in 2..minOf(4, digits.length - 2)) {
                val prefix = leader.take(size)
                val consumed = digits.take(size)
                if (index.initialsOf(prefix, consumed) == heads.take(size))
                    add(Chip(prefix, 0, consumed, digits.drop(size), "rule"))
            }
            val first = Chip(leader.take(1), 0, digits.take(1), digits.drop(1), "rule")
            add(first)
            // Only a verified reading may supply alternatives for the first digit.
            val key = index.initialWords(digits).firstOrNull { it.first == leader }?.second ?: return@buildList
            val syllable = index.readingOf(leader, key)?.substringBefore(' ') ?: return@buildList
            if (syllable.firstOrNull() != heads.first()) return@buildList
            val limit = size + 4
            for (word in characters(syllable).orEmpty()) {
                if (word.length == 1 && none { it.word == word }) add(first.copy(word = word))
                if (size >= limit) break
            }
        }
    }

    /** The first full syllable remains selectable while the character table warms up. */
    fun mixedHead(digits: String, leader: String, reading: String?): Chip? {
        val first = reading?.substringBefore(' ') ?: return null
        if (leader.length < 3 || first.length < 2) return null
        val chip = Chip(leader.take(1), 0, digits.take(first.length), digits.drop(first.length), "rule")
        return chip.takeIf { continuation(digits, leader, reading, it) != null }
    }

    /** Only offer an independent two-character word with the same syllable boundaries. */
    fun mixedPair(digits: String, leader: String, reading: String?, index: CommonReadings): Chip? {
        if (leader.length < 4 || reading == null) return null
        val pair = leader.take(2)
        val spelling = reading.split(' ', limit = 3).take(2).joinToString(" ")
        val code = NineKeyCandidateRules.encodeDigits(spelling)
        if (code.length <= 2 || !digits.startsWith(code)) return null
        if (index.readingOf(pair, code) != spelling && index.previewSpelling(pair, code) != spelling) return null
        val chip = Chip(pair, 0, code, digits.drop(code.length), "rule")
        return chip.takeIf { continuation(digits, leader, reading, it) != null }
    }

    data class Continuation(val word: String, val spelling: String)

    /** Carry only a dictionary-verified mixed leader across an exact prefix tap. */
    fun continuation(digits: String, leader: String?, reading: String?, chip: Chip): Continuation? {
        if (leader == null || reading == null || chip.word.isEmpty() || !leader.startsWith(chip.word) ||
            chip.consumedDigits + chip.remainingDigits != digits || chip.remainingDigits.isEmpty()) return null
        val parts = if (reading.length == leader.length && reading.length == digits.length &&
            reading.all { it in 'a'..'z' }) reading.map(Char::toString) else reading.split(' ')
        if (parts.size != leader.length || parts.any { it.isEmpty() || it.any { c -> c !in 'a'..'z' } }) return null
        val split = chip.word.length
        val tail = parts.drop(split)
        if (tail.size < 2 || tail.none { it.length == 1 }) return null
        if (NineKeyCandidateRules.encodeDigits(parts.take(split).joinToString("")) != chip.consumedDigits) return null
        val spelling = tail.joinToString(" ")
        if (NineKeyCandidateRules.encodeDigits(spelling) != chip.remainingDigits) return null
        return Continuation(leader.drop(split), spelling)
    }

    /** Keep the last syllable after a prefix tap, but never guess across a split boundary. */
    fun suffix(digits: String, reading: String?, chip: Chip): String? {
        if (chip.remainingDigits.isEmpty() || chip.consumedDigits + chip.remainingDigits != digits) return null
        val parts = NineKeyPreviewText.exactSegmentation(digits, reading)?.syllables ?: return null
        return parts.lastOrNull()?.takeIf {
            parts.size > 1 && NineKeyCandidateRules.encodeDigits(it) == chip.remainingDigits
        }
    }

    fun merge(full: List<String>, chips: List<Chip>): List<String> {
        if (chips.isEmpty()) return full
        val words = LinkedHashSet<String>()
        // Preserve the best complete readings, then make a shorter correction reachable.
        val longSentence = (full.firstOrNull()?.length ?: 0) >= 4
        words.addAll(full.take(if (longSentence) 1 else 2))
        words.add(chips.first().word)
        if (!longSentence) words.addAll(full.take(5))
        chips.forEach { words.add(it.word) }
        words.addAll(full)
        return words.toList()
    }
}
