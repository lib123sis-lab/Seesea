// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.correction.NeighborCorrection
import org.fcitx.fcitx5.android.data.ranking.JiebaPos
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.CorrectionSearch
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates.PLACEHOLDER_INDEX
import org.fcitx.fcitx5.android.input.candidates.QuestionReadings
import org.fcitx.fcitx5.android.input.candidates.RemainderCandidateFilter
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars

/** Apply grammar and spelling suggestions for this frame. Defer ambiguous repairs until
 * literal readings have been restored, before the final user selection pass. */
internal class StripCorrections(
    private val code: String,
    private val verified: List<String>,
    private val favorites: Set<String>,
    private val types: Map<Int, CandidateChipType>,
    private val full: NineKeyFull?,
    private val lookups: StripFrameLookups,
    private val promotedPhrase: String?,
    private val hidden: (String) -> Boolean = HiddenCandidates::isHidden,
) {
    private var literalLocation: String? = null
    private var backup: AdaptiveCorrection.Hit? = null
    private var hits = emptyList<AdaptiveCorrection.Hit>()
    var active = false
        private set
    var defer: ((String) -> Boolean)? = null

    private fun protectedChoice(word: String, id: Int) = word in favorites ||
        id <= PERSONAL_INDEX_BASE || id in learnedIndices || types[id] == CandidateChipType.CONTACT

    fun question(page: StripEntries, near: () -> Boolean) = with(page) {
        val known = full?.readyWordLookup() ?: return@with
        val tags = JiebaPos.current
        val grammar = QuestionReadings
        val reading = grammar.completedMeasure(code, words.first(), lookups::words)
            ?: grammar.conversion(code, lookups::words, tags::posOf)
            ?: grammar.analyze(code, near(), lookups::words, known, tags::posOf, NeighborCorrection::adjacent)
            ?: return@with
        if (hidden(reading.word)) return@with
        val choice = if (reading.alternative?.let(hidden) == true)
            reading.copy(alternative = null) else reading
        val protected = favorites.toMutableSet()
        for (i in words.indices) if (protectedChoice(words[i], ids[i])) protected.add(words[i])
        if (!choice.canOrder(words.first(), words.first() in protected, promotedPhrase, verified)) return@with
        fun weak(word: String) = choice.weak(word) && word !in protected && !known(word) && !tags.has(word)
        replace(choice.rank(words, ids, QUESTION_INDEX_BASE, ::weak))
        active = true
        val previous = defer
        defer = { w -> w != choice.word && w != choice.alternative &&
            w !in protected && (weak(w) || previous?.invoke(w) == true) }
    }

    private fun matchesInitials(word: String): Boolean {
        val reading = full?.readyPinyinOf(word) ?: SingleSyllableChars.primarySyllables(word) ?: return false
        var pos = 0
        for (i in reading.indices) {
            if (i > 0 && reading[i - 1] != '\'' && reading[i - 1] != ' ') continue
            if (reading[i] != code.getOrNull(pos++)) return false
        }
        return pos == code.length
    }

    fun apply(
        page: StripEntries, suggestions: List<AdaptiveCorrection.Hit>,
        firstPage: Boolean, matchingInitials: List<String>, trustedHead: String?,
    ) = with(page) {
        hits = suggestions.filterNot { hidden(it.word) || it.word in favorites }
        backup = hits.singleOrNull()?.takeIf { it.contextBackup && firstPage }
        val pick = hits.firstOrNull()?.takeIf { promotedPhrase == null && !it.contextBackup } ?: return@with
        if (words.isEmpty() || ids.first() == PLACEHOLDER_INDEX) {
            backup = pick
            return@with
        }
        val head = words.first()
        val ticket = ids.first()
        val known = full?.readyWordLookup()
        // A four-key abbreviation can already have several complete native
        // readings unknown to the smaller correction dictionary. Do not let
        // a late one-edit suggestion displace those tickets on the first row.
        val literalInitials = pick.abbreviated && pick.target != code &&
            code.length in 3..8 && code.none { it in "aeiouv" } &&
            (0 until minOf(3, words.size)).any { i ->
                val word = words[i]
                word.length == code.length && (word in matchingInitials ||
                    ((ids[i] >= 0 || types[ids[i]] == CandidateChipType.ABBREV ||
                        ids[i] in nativeAlternativeIndices) && matchesInitials(word)))
            }
        val protected = literalInitials || verified.isNotEmpty() || head in matchingInitials || head == trustedHead ||
            protectedChoice(head, ticket) ||
            lookups.words(code).isNotEmpty() ||
            (head.length > 1 && RemainderCandidateFilter.pinyinOf(head) == code &&
                (known?.invoke(head) == true || JiebaPos.current.has(head)))
        // The engine may treat a literal split like ni'o as a complete word.
        // Keep that head, but still allow a tightly aligned gap as a choice.
        // Exact dictionary readings were already checked by CorrectionSearch.
        if (!pick.strong && !pick.abbreviated && pick.edits == 2 &&
            verified.isEmpty() && head !in matchingInitials &&
            pick.substitutions.isEmpty() && CorrectionSearch.missingPair(code, pick.target) >= 0) {
            backup = pick
            return@with
        }
        if (protected && !pick.strong && code.length < 4) return@with
        val position = when {
            literalInitials -> minOf(3, words.size)
            pick.abbreviated && code.length in 4..5 && verified.isEmpty() &&
                code.none { it in "aeiouv" } && pick.edits == 1 -> 1
            protected -> minOf(3, words.size)
            pick.strong -> 0
            code.length >= 6 -> 1
            else -> minOf(3, words.size)
        }
        val items = ArrayList<Pair<String, Int>>(words.size + 2)
        for (i in words.indices) if (ids[i] != PLACEHOLDER_INDEX) items.add(words[i] to ids[i])
        val count = if (literalInitials || (protected && code.length > 4) || pick.strong) 1 else 2
        for (slot in 0 until minOf(count, hits.size)) {
            val hit = hits[slot]
            val at = minOf(position + slot, items.size)
            val old = items.indexOfFirst { it.first == hit.word }
            if (old in 0..at || (old >= 0 && protectedChoice(hit.word, items[old].second))) continue
            val entry = if (old >= 0) items.removeAt(old) else hit.word to (ADAPTIVE_INDEX_BASE - slot)
            items.add(at, entry)
            active = true
        }
        if (pick.strong && items.firstOrNull()?.first == pick.word && !protected) {
            val previous = defer
            val retained = hits.mapTo(mutableSetOf()) { it.word }
            for ((word, id) in items) if (protectedChoice(word, id)) retained.add(word)
            val tags = JiebaPos.current
            fun weak(word: String) = word !in retained && word.length >= pick.word.length &&
                word.all { it in '㐀'..'鿿' } && known?.invoke(word) == false && !tags.has(word)
            val later = items.filter { weak(it.first) }
            if (later.isNotEmpty()) {
                items.removeAll(later.toSet())
                items.addAll(later)
            }
            defer = { word -> word !in retained && (weak(word) || previous?.invoke(word) == true) }
        }
        replace(Array(items.size) { items[it].first } to IntArray(items.size) { items[it].second })
    }

    // The stable pass runs before literal questions are inserted. Resolve the winner from
    // this frame only, even if the decoder changed the source ticket or a repair is pending.
    fun preferComplete(
        page: StripEntries, matchingInitials: List<String>, trustedHead: String?,
        reading: (String) -> String? = { SingleSyllableChars.primarySyllables(it)?.replace("'", "") },
    ) = with(page) {
        val head = words.firstOrNull() ?: return@with
        val ticket = ids.first()
        if (active || words.size < 2 || favorites.isNotEmpty() || head == trustedHead ||
            head in matchingInitials || head in verified || protectedChoice(head, ticket) ||
            (ticket < 0 && ticket !in generatedIndices && ticket !in nativeAlternativeIndices)) return@with
        val literal = literalLocation ?: verified.singleOrNull()
        if (literal == null) {
            // A missing onset is still a repair. Do not extend its scope to internal
            // gaps or ambiguous words just because a literal question was unavailable.
            val repair = backup?.takeIf { it.missingCityOnset } ?: return@with
            if (ticket >= 0 && verified.isEmpty() && promotedPhrase == null &&
                words[1] == repair.word && ids[1] == ADAPTIVE_INDEX_BASE &&
                CorrectionBackup.brokenQuestion(words, repair.word) && lookups.words(code).isEmpty() &&
                full?.readyWordLookup()?.invoke(head) != true && !JiebaPos.current.has(head)) promote(1, 0)
            return@with
        }
        if (code.length !in 8..48 || code.any { it !in 'a'..'z' } ||
            literal.length < 4 || head.length < literal.length || head == literal ||
            (promotedPhrase != null && promotedPhrase != literal) ||
            head.any { it !in '㐀'..'鿿' } || literal.any { it !in '㐀'..'鿿' } ||
            head.last() in "吗嗎呢么麼嘛" || hidden(literal)) return@with
        val at = words.indexOf(literal)
        if (at < 1 || (1..at).any { protectedChoice(words[it], ids[it]) }) return@with
        val packed = lookups.words(code)
        if (head in packed || (literalLocation != null && packed.isNotEmpty()) ||
            full?.readyWordLookup()?.invoke(head) == true ||
            JiebaPos.current.has(head)) return@with
        val question = code.endsWith("ma") && literal.endsWith("吗")
        if (!question && ticket !in generatedIndices) {
            // An actual native homophone, unknown reading or selectable stem keeps its slot.
            val spelling = reading(head)
            if (spelling.isNullOrEmpty() || code.startsWith(spelling)) return@with
        }
        promote(at, 0)
        // On a narrow strip only two questions fit. Once the untrusted engine
        // head has yielded to the literal place, keep its paired repair visible
        // too. Move the existing ticket, never synthesize a second selection.
        val repair = backup
        if (at == 1 && question && literalLocation == literal && repair?.contextBackup == true &&
            ids.getOrNull(2) == ADAPTIVE_INDEX_BASE && words[2] == repair.word &&
            !protectedChoice(words[2], ids[2])) {
            promote(2, 1)
        }
    }

    // When two whole questions fill the strip, offer one literal and one repair.
    // Keep the second literal in the list with its own selection identity.
    fun pairVisibleQuestions(page: StripEntries, guaranteed: Int) = with(page) {
        val repair = backup ?: return@with
        if (guaranteed != 2 || !repair.contextBackup || repair.missingCityOnset ||
            words.size < 3 || words[1] != literalLocation || ids[1] != QUESTION_INDEX_BASE ||
            ids[2] != ADAPTIVE_INDEX_BASE || words[2] != repair.word ||
            favorites.isNotEmpty() || (0..2).any { protectedChoice(words[it], ids[it]) }) return@with
        val head = words[0]
        val subject = org.fcitx.fcitx5.android.input.candidates.CommonReadings.questionStart(code)?.second ?: return@with
        if (head.length == words[1].length && head.startsWith(subject) && head.endsWith("吗") &&
            head.all { it in '㐀'..'鿿' }) promote(2, 1)
    }

    // A complete location reading has its own whole-spelling ticket. Keep the
    // native entry and every correction, including questions with a missing onset.
    fun offerPlace(page: StripEntries, prior: ((String) -> Boolean)?,
                   place: (String) -> String?): Boolean = with(page) {
        if (active || verified.isNotEmpty() || promotedPhrase != null || code.length !in 10..26 ||
            !code.endsWith("ma") || ids.any { it in (QUESTION_INDEX_BASE - 1)..QUESTION_INDEX_BASE })
            return@with false
        val (start, prefix) = org.fcitx.fcitx5.android.input.candidates.CommonReadings.questionStart(code)
            ?: return@with false
        if (code.length <= start.length + 2) return@with false
        val location = place(code.substring(start.length, code.length - 2)) ?: return@with false
        val question = prefix + location + "吗"
        if (hidden(question) || hidden(location)) return@with false
        if (question in words) {
            literalLocation = question
            return@with false
        }
        val expanded = CorrectionBackup.place(words, ids, question, QUESTION_INDEX_BASE,
            PLACEHOLDER_INDEX, true, protected = ::protectedChoice) ?: return@with false
        replace(expanded)
        literalLocation = question
        defer = if (prior == null) null else { word -> word != question && prior(word) }
        true
    }

    fun reserve(page: StripEntries, prior: ((String) -> Boolean)?): Boolean = with(page) {
        val hit = backup ?: return@with false
        val reserved = CorrectionBackup.place(words, ids, hit.word, ADAPTIVE_INDEX_BASE,
            PLACEHOLDER_INDEX, hit.contextBackup, protected = ::protectedChoice) ?: return@with false
        replace(reserved)
        val accepted = hit.word
        val twin = hit.takeIf { !it.contextBackup && it.edits == 2 && !it.abbreviated }?.let { first ->
            hits.firstOrNull { !it.abbreviated && it.edits == 2 &&
                CorrectionSearch.movedGap(code, first.target, it.target) }
        }
        if (twin != null) {
            CorrectionBackup.place(words, ids, twin.word, ADAPTIVE_INDEX_BASE - 1, PLACEHOLDER_INDEX,
                false, if (words.first() == accepted) 1 else 2, ::protectedChoice)?.let { replace(it) }
        }
        defer = if (prior == null) null else { word -> word != accepted && word != twin?.word && prior(word) }
        true
    }
}
