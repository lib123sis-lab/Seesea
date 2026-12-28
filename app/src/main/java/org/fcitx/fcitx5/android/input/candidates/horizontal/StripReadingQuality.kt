// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.lm.WordBigramProvider
import org.fcitx.fcitx5.android.data.ranking.JiebaPos
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.candidates.BackupPriority
import org.fcitx.fcitx5.android.input.candidates.CandidateQuality
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.CompositionQuality
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.RemainderCandidateFilter
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.sentence.SentenceBackupOrder

/** Quality rules shared by the visible candidates and the expanded grid for one spelling.
 * The grid retains predicates, never a reference to the view or the mutable ranking pass. */
internal class StripReadingQuality(
    private val code: String,
    private val verified: List<String>,
    private val favorites: Set<String>,
    private val types: Map<Int, CandidateChipType>,
    private val full: NineKeyFull?,
) {
    var reject: ((String) -> Boolean)? = null
        private set
    var defer: ((String) -> Boolean)? = null
        private set
    var weakSegment: ((String) -> Boolean)? = null
        private set

    fun rank(
        page: StripEntries, literal: Boolean, firstPage: Boolean, partial: Boolean,
        previousCode: String, scores: (String, List<String>) -> Map<String, Double>,
    ) = with(page) {
        if (firstPage) reorder(CandidateQuality.order(
            words.asList(), verified, { ids[it] in generatedIndices },
            { ids[it] >= 0 || ids[it] in nativeAlternativeIndices },
            { words[it] in favorites || types[ids[it]] == CandidateChipType.CONTACT }
        ))
        if (code.length !in 3..48 || !code.all { it in 'a'..'z' }) return@with
        val stale = if (literal && code.length >= 9 && code.last() in "ng" && words.size > 1)
            checkEnding(previousCode) else null
        if ((partial || words.firstOrNull()?.length == 3) && words.size > 2) checkSegment(partial)
        if (!literal) return@with
        checkComposition(firstPage, scores)
        if (stale != null) {
            val previous = reject
            val retained = words.toHashSet()
            reject = { word -> word !in retained && (stale(word) || previous?.invoke(word) == true) }
        }
    }

    private fun StripEntries.checkEnding(previousCode: String): ((String) -> Boolean)? {
        val guard = LongReadingGuard(code, RemainderCandidateFilter::pinyinOf,
            SingleSyllableChars::exactCharactersIfReady)
        val pins = favorites
        val protectedWords = verified.toSet() + pins
        val keep = guard.order(words.asList(), { i ->
            ids[i] >= 0 && words[i] !in protectedWords
        }, { it in verified || RemainderCandidateFilter.pinyinOf(it) == code }, previousCode)
        if (keep != null) select(keep)
        val best = words.firstOrNull()
        if (keep != null || (best != null && best.length >= 4 &&
            (best in verified || RemainderCandidateFilter.pinyinOf(best) == code))) {
            return { word -> word !in protectedWords && guard.stale(word) }
        }
        return null
    }

    private fun StripEntries.checkSegment(partial: Boolean) {
        val lookup = full?.readyWordLookup() ?: return
        val boundary = CompositionQuality(
            words.first(), false, verified, lookup)
        val pins = favorites
        val lexicon = full
        val code = this@StripReadingQuality.code
        val motion = words.first().let { it.length == 3 && it[0] in "去来回到" &&
            code.length >= 6 && code.any { letter -> letter in "aeiouv" } && lookup(it.substring(1)) }
        val winner = words.first()
        val endings = if (winner.length in 3..16 && code.length > winner.length &&
            code.length >= 5 && code.any { it in "aeiouv" }) {
            val last = winner.last().toString()
            (minOf(6, code.length - winner.length + 1) downTo 1).firstNotNullOfOrNull { size ->
                SingleSyllableChars.exactCharactersIfReady(code.takeLast(size))?.takeIf { last in it }
            }.orEmpty()
        } else emptyList()
        val exact = verified
        fun weak(text: String): Boolean {
            if (text in pins || text in exact) return false
            if (boundary.weakSegment(text) || boundary.weakCompletion(text, endings)) return true
            if (!motion || text.length != 2 || !lookup(text)) return false
            val spelling = lexicon.pinyinOf(text)?.replace("'", "") ?: return false
            return !code.startsWith(spelling)
        }
        defer = ::weak
        if (partial || motion) weakSegment = ::weak
        reorder(BackupPriority.order(
            words.size, { i -> i > 0 && (ids[i] >= 0 ||
                ids[i] in nativeAlternativeIndices || isCommonIndex(ids[i])) &&
                words[i] !in pins && types[ids[i]] != CandidateChipType.CONTACT }
        ) { weak(words[it]) })
    }

    private fun StripEntries.checkComposition(
        firstPage: Boolean, scores: (String, List<String>) -> Map<String, Double>,
    ) {
        val head = words.firstOrNull().orEmpty()
        val initials = code.length in 3..8 && head.length == code.length &&
            code.none { it in "aeiouv" } && verified.isEmpty()
        val known = full?.readyWordLookup() ?: return
        if ((head.length !in 3..32 && !(head.length == 2 && head[0] == head[1])) ||
            !head.all { it in '㐀'..'鿿' } || (!initials && head !in verified && head.length < 4)) return
        val quality = CompositionQuality(
            head, initials, verified, known)
        reorder(quality.indices(words.asList()) { i ->
            val id = ids[i]
            (id >= 0 || id in generatedIndices || id in nativeAlternativeIndices) && words[i] !in favorites
        })
        // Keep pins, learned entries, contacts, actions and the current winner fixed.
        val pinned = favorites
        fun movable(i: Int): Boolean {
            val id = ids[i]
            return i > 0 && (id >= 0 || id in generatedIndices || id in nativeAlternativeIndices || isCommonIndex(id)) &&
                words[i] !in pinned && types[id] != CandidateChipType.CONTACT
        }
        val initialCode = code.takeIf { initials && ('n' in it || 'l' in it) }
        val typedCode = code
        val ending = if (head.length >= 4 && typedCode.length >= 9 && !initials)
            CommonReadings.current.continuation(typedCode)
                ?.takeIf { it.word == head }?.let {
                    ReadingBoundary(head, it.reading.split(' '), SingleSyllableChars::exactCharactersIfReady,
                        verified.toSet() + head) { w ->
                        known(w) || JiebaPos.current.has(w)
                    }
                } else null
        fun deferBackup(word: String): Boolean = quality.defer(word) ||
            ending?.shortenedEnding(word, typedCode) == true ||
            (initialCode != null && ReadingBoundary.initialConflict(initialCode, head, word,
                conflicts = SingleSyllableChars::conflictingInitial))
        reorder(BackupPriority.order(
            words.size, ::movable
        ) { deferBackup(words[it]) })
        for (slot in 1..2) {
            val from = quality.prefixSlot(words.asList(), slot) { i ->
                ids[i] >= 0 && words[i] !in favorites
            } ?: continue
            promote(from, slot)
        }
        if (head.length in 4..16 && firstPage) {
            fun comparable(i: Int): Boolean {
                val id = ids[i]
                return i > 0 && words[i].length == head.length &&
                    (id >= 0 || id in generatedIndices || id in nativeAlternativeIndices) &&
                    words[i] !in verified && words[i] !in favorites &&
                    !quality.speculativeInitial(words[i]) && !quality.weakSplice(words[i])
            }
            val pool = (1 until minOf(words.size, 24)).asSequence()
                .filter(::comparable).map { words[it] }.distinct().take(12).toList()
            val weights = scores(code, pool)
            reorder(SentenceBackupOrder.order(
                words.asList(), weights, ::comparable))
        }
        val retained = words.toHashSet()
        reject = { word -> word !in retained && quality.reject(word) }
        val protected = words.indices.filterNot(::movable).mapTo(mutableSetOf()) { words[it] }
        val earlier = defer
        defer = { word -> word !in protected && word !in pinned &&
            (earlier?.invoke(word) == true || deferBackup(word)) }
    }

    fun checkBackups(
        page: StripEntries, mixedTail: String?, mixedWord: String?, mixedReading: String?,
        mixedPenultimate: String?,
    ) = with(page) {
        if (!code.all { it in 'a'..'z' }) return@with
        if (code.length in 5..39 && words.isNotEmpty())
            checkBoundary(mixedTail, mixedWord, mixedReading, mixedPenultimate)
        if (code.length in 4..12 && words.size >= 3 && words.first().length == 2) rankPairs()
    }

    private fun StripEntries.checkBoundary(
        mixedTail: String?, mixedWord: String?, mixedReading: String?, mixedPenultimate: String?,
    ) {
        val db = CommonReadings.current
        val exact = db.exactWords(code)
        val continuation = db.continuation(code)?.takeIf { it.word in words }
        val syllables = exact.firstOrNull()?.let { db.readingOf(it, code) }?.split(' ')
            ?: continuation?.takeIf { code.length >= it.lastStart &&
                it.reading.replace(" ", "").startsWith(code) }?.reading?.split(' ').orEmpty()
        val shared = if (continuation == null && exact.isEmpty()) db.sharedEndings(code) else emptyList()
        val suggestion = continuation?.word ?: mixedTail?.takeIf { it in words }
        val mixedRunner = mixedWord?.takeIf { it == words.getOrNull(1) }
        if (suggestion == null && syllables.size < 3 && shared.isEmpty() && mixedRunner == null) return
        val pins = favorites
        val preserve = pins + exact + verified
        val lead = words.first()
        val tags = JiebaPos.current
        val known = full?.readyWordLookup()
        val probe = ReadingBoundary(suggestion, syllables, SingleSyllableChars::exactCharactersIfReady, preserve)
        val weakShared = known != null && shared.isNotEmpty() &&
            ReadingBoundary.weakLead(lead, shared, { tags.posOf(it) == "a" }, { tags.has(it) || known(it) })
        if (known != null && lead !in preserve && words.size > 1 &&
            ids.first() !in learnedIndices &&
            types[ids.first()] != CandidateChipType.CONTACT &&
            (weakShared ||
                (mixedRunner != null && mixedReading != null && !known(lead) && !tags.has(lead) &&
                    (ReadingBoundary.mismatchedMixedEdge(code, lead, mixedRunner, mixedReading,
                        SingleSyllableChars::exactCharactersIfReady) ||
                        ReadingBoundary.initialConflict(code, mixedRunner, lead, mixedReading,
                            SingleSyllableChars::conflictingInitial)) &&
                    !CandidateQuality.supported(lead)) ||
                (mixedTail != null && suggestion == mixedTail &&
                    ((probe.redundantTail(lead) && !known(lead) && !tags.has(lead)) ||
                        ReadingBoundary.weakMixedLead(lead, mixedTail, { tags.has(it) || known(it) },
                            CandidateQuality::supported,
                            mixedPenultimate, SingleSyllableChars::exactCharactersIfReady))) ||
                (suggestion != null && lead.length == 4 && tags.posOf(lead.take(2)) == "a" &&
                    !known(lead) && probe.conflicts(lead)))) {
            var end = 0
            while (end < words.lastIndex) {
                val next = words[end + 1]
                if (next in pins || (next !in shared && next != suggestion && next != mixedRunner)) break
                end++
            }
            // Retain the literal ticket behind the leading choices, without moving pins.
            if (weakShared && end > 0) {
                while (end < minOf(5, words.lastIndex) && ids[end + 1] >= 0 &&
                    words[end + 1] !in pins) end++
            }
            demoteFirst(end)
        }
        val head = words.first()
        val stem = if (weakShared && head in shared) lead.take(2) else null
        val tails = if (head in exact && head.length == 4 && syllables.size == 4)
            db.exactWords(syllables[2] + syllables[3]) else emptyList()
        val indexedHead = head.takeIf { known != null && tails.isNotEmpty() && it.takeLast(2) in tails }
        val fence = ReadingBoundary(suggestion, syllables, SingleSyllableChars::exactCharactersIfReady,
            preserve + head, stem, indexedHead) { word ->
            word in tails || tags.has(word) || known?.invoke(word) == true
        }
        val kept = words.indices.filter { i ->
            val id = ids[i]
            val auxiliary = id in learnedIndices ||
                types[id] == CandidateChipType.CONTACT
            auxiliary || words[i] in favorites || !fence.conflicts(words[i])
        }
        if (kept.size < words.size) select(kept)
        val prior = reject
        reject = { word -> fence.conflicts(word) || prior?.invoke(word) == true }
    }

    // A credible pair outranks two independently plausible characters. Leave the tail untouched.
    private fun StripEntries.rankPairs() {
        val known = full?.readyWordLookup() ?: return
        val tags = JiebaPos.current
        if (!tags.has(words[0]) && words[0] !in verified) return
        val model = WordBigramProvider.get()?.takeIf { it.isLoaded }
        reorderPrefix(BackupPriority.order(
            minOf(24, words.size),
            { i -> i > 0 && ids[i] >= 0 && words[i] !in favorites }
        ) { i ->
            val w = words[i]
            i > 0 && w.length == 2 && w[0] != w[1] && w.all { it in '㐀'..'鿿' } &&
                w !in verified && !tags.has(w) && !known(w) &&
                (model?.bigram(w.take(1), w.takeLast(1)) ?: 0f) >= 0f
        })
    }
}
