/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.PinyinSpill
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.candidates.CommonPhrases
import org.fcitx.fcitx5.android.input.candidates.HotwordCandidates
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion
import org.fcitx.fcitx5.android.input.candidates.EnglishHabit
import org.fcitx.fcitx5.android.input.candidates.RemainderCandidateFilter
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.data.pinyin.MathSymbolSuggestions
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.input.candidates.ReadingContext
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.data.ranking.LearnedCandidateScoring.SelectionSlots

/** One spelling's evidence, used first to merge readings and again after personal,
 * stable and correction passes. The adapter and asynchronous queries never own this object. */
internal class StripReadingOrder(
    private val source: StripSourcePage,
    private val grid: GridFilters,
) {
    /** Shared with the expanded window. Keep only the spelling and its predicates,
     * never a reference to the live source, view, or page arrays. */
    class GridFilters {
        var code = ""
        var reject: ((String) -> Boolean)? = null
        var defer: ((String) -> Boolean)? = null
    }

    private var trustedHead: String? = null
    private var mixedTail: String? = null
    private var mixedWord: String? = null
    private var mixedReading: String? = null
    private var mixedPenultimate: String? = null
    private var wholePhrase: String? = null
    private var matchingInitials: List<String> = emptyList()
    private var priorityPair: Pair<String, String>? = null
    private var neighbor: String? = null
    private var priorityTicket = 0
    private var swappedHead: String? = null
    private var fullBackup: String? = null
    private var verified: List<String> = emptyList()
    private var packedReadings: List<String> = emptyList()

    fun mergeReadings(): Unit = with(source) {
        if (doublePinyin || englishMode || emailShown || preeditHadCommittedPart || t9EnglishActive() ||
            placeholder != null || PasswordFieldPolicy.isPassword(service.currentInputEditorInfo)) return@with
        val code = ranking.phraseCode().replace("'", "").replace(" ", "")
        if (code.length < 2) return@with
        val readings = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
        val exactRow = if (code.length <= 6) SingleSyllableChars.exactCharactersIfReady(code) else emptyList()
        val app = if (code.length in 3..4 && !englishMode && local.isEmpty() && exactRow?.isEmpty() == true)
            readings.appInitial(code, HotwordCandidates.prominentApps()) else null
        val correctionPolicy = CorrectionPolicy.read(context)
        val allowCorrection = correctionPolicy.near
        val completeSyllable = local.isEmpty() && SingleSyllableChars.preferLiteralReading(code)
        val compactReadings = if (completeSyllable) readings.lookup(code, false).exactOnly()
            else readings.lookup(code, correctionPolicy)
        val baseReadings = if (completeSyllable || paging.deepActive || local.isNotEmpty())
            compactReadings else SceneHomophones.enrich(compactReadings, entries.words.firstOrNull(),
                readings::supplementalScore, { frame.lookups.words(code) }, HiddenCandidates::isHidden
            ).withPackedWord(code, frame.full)
                .takeUnless { it !== compactReadings && HiddenCandidates.isHidden(it.exact.first()) }
                ?: compactReadings
        verified = baseReadings.exact
        val canComplete = !englishMode && local.isEmpty() && !completeSyllable &&
            !preeditHadCommittedPart && !paging.deepActive && baseReadings.exact.isEmpty() &&
            baseReadings.priorityInitials.isEmpty() && app == null &&
            userFirst == null && explicitPin == null && NineKeyLocalCandidates.preedit() == null
        val completion = if (canComplete) readings.continuation(code)?.takeUnless { HiddenCandidates.isHidden(it.word) } else null
        if (canComplete) {
            mixedTail = baseReadings.mixedCompletion?.takeUnless(HiddenCandidates::isHidden)
            mixedPenultimate = baseReadings.mixedPenultimate
            mixedReading = baseReadings.uniqueMixedReading
            if (mixedReading != null) mixedWord = baseReadings.abbreviated.singleOrNull()
                ?.takeUnless(HiddenCandidates::isHidden)
        }
        val suggestions = when {
            mixedTail != null -> listOfNotNull(mixedTail)
            completion != null -> listOf(completion.word)
            canComplete && code.length >= 7 -> readings.sharedEndings(code).filterNot { HiddenCandidates.isHidden(it) }
            else -> emptyList()
        }
        val complement = if (app == null && !englishMode && !doublePinyin && local.isEmpty() &&
            !preeditHadCommittedPart && !paging.deepActive && userFirst == null && explicitPin == null &&
            baseReadings.exact.isEmpty() && baseReadings.priorityInitials.isEmpty() &&
            NineKeyLocalCandidates.preedit() == null) readings.negativeComplement(code)?.takeIf {
                it in baseReadings.abbreviated && !HiddenCandidates.isHidden(it) &&
                    ReadingContext.fitsComplement(it, queries.contextPreviousText)
            } else null
        val matches = if (suggestions.isNotEmpty()) baseReadings.copy(
            abbreviated = (suggestions + baseReadings.abbreviated).distinct().take(10)
        ) else baseReadings.withInitial(complement ?: app?.takeIf { it in baseReadings.abbreviated }).let { hits ->
            if (hits.exact.size >= 2 || (hits.exact.isEmpty() && hits.abbreviated.size >= 2 &&
                    !englishMode && local.isEmpty() && !preeditHadCommittedPart && !paging.deepActive &&
                    userFirst == null && explicitPin == null && app == null &&
                    code.length in 3..6 && code.none { it in "aeiouv" } && NineKeyLocalCandidates.preedit() == null))
                hits.inContext(queries.contextPreviousText) else hits
        }
        if (matches.words.isNotEmpty()) {
            if (local.isEmpty() && matches.exact.isEmpty() && !matches.contextual && app == null) {
                priorityPair = matches.initialPair(code)
                priorityPair?.let { priorityTicket = COMMON_INDEX_BASE - matches.words.indexOf(it.second) }
                swappedHead = matches.correction?.takeIf { word ->
                    code.length >= 5 && code[0] in "iuv" && code[1] in 'a'..'z' &&
                        word in readings.exactWords(code[1].toString() + code[0] + code.substring(2))
                }
            }
            val first = entries.words.firstOrNull()
            val protect = first != null && ((baseReadings !== compactReadings &&
                first.length >= 4 && first !in matches.exact &&
                matches.exact.singleOrNull()?.endsWith("吗") != true) || first == userFirst || first == explicitPin ||
                (first == promotedPhrase && (first.length >= code.length || matches.priorityInitials.isEmpty())) ||
                isFavorite(first) ||
                ((completeSyllable || !matches.prefixOnly(first)) &&
                    entries.ids.first() in learnedIndices))
            if (!protect && local.isEmpty() && !completeSyllable) {
                wholePhrase = matches.wholePhrase(code)?.takeUnless(HiddenCandidates::isHidden)
                if (wholePhrase?.length == code.length && matches.exact.isEmpty()) {
                    matchingInitials = matches.abbreviated
                }
            }
            val oldPositions = HashMap<String, Int>(entries.words.size * 2)
            entries.words.forEachIndexed { index, word -> oldPositions.putIfAbsent(word, index) }
            val original = if (!protect && !englishMode && local.isEmpty() &&
                NineKeyLocalCandidates.preedit() == null && matches.exact.any { it.length == 2 } &&
                code.all { it in 'a'..'z' }
            ) {
                // Complete two-syllable readings already have dictionary evidence. Do not
                // invent competitors by pairing two unrelated single-character choices.
                val segmentation = readings.readingOf(matches.exact.first { it.length == 2 }, code)
                val allowed = segmentation?.substringBefore(' ')
                    ?.let { SingleSyllableChars.exactCharactersIfReady(it) }.orEmpty()
                val endings = segmentation?.substringAfter(' ')
                    ?.let { SingleSyllableChars.exactCharactersIfReady(it) }.orEmpty()
                ReadingPresentation.twoSyllableChoices(
                    entries.words, entries.ids, matches.exact, allowed, endings, code,
                    source::isFavorite, { RemainderCandidateFilter.pinyinOf(it) }
                ) { ticket ->
                    ticket in nativeAlternativeIndices ||
                        ticket in generatedIndices ||
                        ticket in (SYLLABLE_INDEX_BASE - 999)..SYLLABLE_INDEX_BASE ||
                        ticket in (FUZZY_INDEX_BASE - 999)..FUZZY_INDEX_BASE ||
                        ranking.auxChipTypes[ticket] == CandidateChipType.SPELL
                }
            } else entries.words.asList()
            val partialLeader = if (!protect && !englishMode && local.isEmpty() && app == null)
                completion?.takeIf { code.length > it.lastStart }?.word ?:
                    readings.partialLeader(code, matches, original.firstOrNull()) else null
            val rankedReadings = ReadingPresentation.merge(
                matches, original, oldPositions, entries.ids, COMMON_INDEX_BASE,
                protect, matches.correction != null && !exactRow.isNullOrEmpty(),
                if (!englishMode && code.all { it in 'a'..'z' } && local.isEmpty()) code else "", partialLeader, allowCorrection,
                secondary = mixedTail ?: completion?.takeIf { code.length <= it.lastStart }?.word
            )
            entries.replace(rankedReadings)
            val winner = entries.words.firstOrNull()
            if (winner != null && (protect || winner == app || winner == partialLeader ||
                    (matches.contextual && winner == matches.abbreviated.firstOrNull()) ||
                    winner in matches.exact || winner in matches.priorityInitials || winner == matches.correction)) trustedHead = winner
        }
        // Fill the tail only. Reuse the whole-reading path and reserve slots
        // 20..51, outside the 26-key exact/initial/mixed/typo range (5+6+4+5).
        if (!paging.deepActive && paging.stripPage == 0 && exactRow?.isEmpty() == true) {
            val tail = if (code.length == 2) readings.letterTail(code, entries.words)
                else frame.lookups.words(code)
            if (local.isEmpty() && code.length >= 3) packedReadings = tail
            verified = ReadingPresentation.withFullReading(verified, tail, code)
            if (local.isEmpty() && trustedHead == null && matches.exact.isEmpty())
                fullBackup = ReadingPresentation.backupFor(code, entries.words.firstOrNull(), tail)
            if (tail.isNotEmpty() || matches.gridOnly.isNotEmpty()) {
                val extra = ReadingPresentation.supplement(tail, matches.gridOnly, entries.words, HiddenCandidates::isHidden)
                if (extra.isNotEmpty()) {
                    entries.replace(entries.words + extra,
                        entries.ids + IntArray(extra.size) { COMMON_INDEX_BASE - 20 - it })
                }
            }
        }
    }

    private fun placePersonal(arithmeticActive: Boolean): List<PinyinCustomPhrase> = with(source) {
        // Apply explicit positions last, after context, emoji and spell suggestions.
        // The dropdown mirrors this snapshot. Never reuse a native prefix ticket for
        // a full shortcut, even if the decoder happened to return the same text.
        val personal = if (emailShown || arithmeticActive || englishMode ||
            preeditHadCommittedPart || PasswordFieldPolicy.isPassword(service.currentInputEditorInfo)
        ) emptyList() else if (localShortcuts.isNotEmpty()) {
            // Side-column selection already restricted these to a specific pronunciation.
            val visible = entries.words.toHashSet()
            localShortcuts.filter { it.value in visible }
        } else userShortcuts.personal(ranking.phraseCode()).filterNot {
            it.value == committedWord || HiddenCandidates.isHidden(it.value)
        }
        if (personal.isNotEmpty()) {
            entries.replace(UserShortcutIndex.place(
                entries.words, entries.ids, personal, if (localShortcuts.isEmpty()) PERSONAL_INDEX_BASE else null
            ))
        }
        personal
    }

    private fun placeContractions(): Unit = with(source) {
        if (englishMode && !t9EnglishActive() && !emailShown &&
            EnglishHabit.permitted(true, true, service.currentInputEditorInfo?.inputType)) {
            val raw = service.appliedHostComposition().orEmpty()
            val offers = EnglishContractions.offers(raw).filterNot {
                HiddenCandidates.isHidden(it)
            }
            if (offers.isNotEmpty() && entries.words.firstOrNull()?.equals(raw, true) == true) {
                val remaining = entries.words.indices.drop(1).filter { j ->
                    val candidate = entries.words[j]
                    offers.none { it.equals(candidate, true) } &&
                        !(raw.equals("you", true) && candidate.lowercase() in setOf("youd", "youl", "youp"))
                }
                val expanded = arrayListOf(entries.words.first())
                val tickets = arrayListOf(entries.ids.first())
                for ((offset, word) in offers.withIndex()) {
                    val ticket = CONTRACTION_BASE - offset
                    expanded.add(word)
                    tickets.add(ticket)
                    ranking.auxChipTypes[ticket] = CandidateChipType.ENGLISH
                }
                for (j in remaining) {
                    expanded.add(entries.words[j])
                    tickets.add(entries.ids[j])
                }
                entries.replace(expanded.toTypedArray(), tickets.toIntArray())
            }
        }
    }

    private fun stabilize(
        personal: List<PinyinCustomPhrase>, stableStrip: StableStrip,
        engineBaseTexts: Array<String>, visibleCount: () -> Int
    ): Unit = with(source) {
        if (panelPreedit.isNotEmpty() && !englishMode && !t9EnglishActive() && local.isEmpty() &&
            NineKeyLocalCandidates.preedit() == null && !preeditHadCommittedPart && !emailShown &&
            personal.isEmpty() && explicitPin == null && userFirst == null &&
            placeholder == null && !passwordFieldNow() && paging.stripPage == 0 && !paging.deepActive) {
            entries.detach()
            val visible = visibleCount()
            stableStrip.apply(panelPreedit, engineBaseTexts, entries.words, entries.ids, visible, trustedHead)
            ReadingPresentation.preferMatchingPrefixes(
                panelPreedit, entries.words, entries.ids, RemainderCandidateFilter::pinyinOf, source::isFavorite,
                generatedIndices, verified
            )
            fullBackup?.let { ReadingPresentation.reserveBackup(it, entries.words, entries.ids, source::isFavorite) }
            if (panelPreedit.length == 1 && panelPreedit[0] in 'a'..'z' && entries.words.size > 3 &&
                SingleSyllableChars.exactCharactersIfReady(panelPreedit)?.isEmpty() == true && !isFavorite(entries.words[2])
            ) {
                val pool = entries.words.take(12)
                val balanced = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current.balancePrefix(pool)
                if (balanced !== pool) {
                    val from = pool.indexOf(balanced[2])
                    val ticket = entries.ids[from]
                    entries.words.copyInto(entries.words, 3, 2, from)
                    entries.ids.copyInto(entries.ids, 3, 2, from)
                    entries.words[2] = balanced[2]
                    entries.ids[2] = ticket
                }
            }
        } else stableStrip.reset()
    }

    private fun updateSegment(continuation: SegmentContinuation): Boolean = with(source) {
        val trackSegment = !englishMode && !emailShown && !t9EnglishActive() && !passwordFieldNow() &&
            NineKeyLocalCandidates.preedit() == null && panelPreedit.isNotBlank()
        if (!trackSegment) continuation.clear()
        else if (preeditHadCommittedPart && entries.words.isNotEmpty() && !isFavorite(entries.words[0])) {
            val pos = continuation.match(panelPreedit, entries.words, entries.ids)
            if (pos > 0) entries.promote(pos, 0)
        }
        trackSegment
    }

    private fun restorePersonalOrder(
        personal: List<PinyinCustomPhrase>, arithmeticActive: Boolean, pinCode: () -> String
    ): Char? = with(source) {
        val singleInitial = panelPreedit.singleOrNull()?.takeIf {
            it in 'a'..'z' && !englishMode && !t9EnglishActive() && local.isEmpty() &&
                NineKeyLocalCandidates.preedit() == null && !preeditHadCommittedPart &&
                !emailShown && !passwordFieldNow() && !paging.deepActive &&
                (it !in "iuv" || (personal.isEmpty() && userFirst == null))
        }
        if (singleInitial != null) {
            entries.replace(InitialCandidateStrip.fill(singleInitial, entries.words, entries.ids,
                INITIAL_INDEX_BASE, HiddenCandidates::isHidden))
        }
        if (local.isEmpty() && !englishMode && !t9EnglishActive() && !emailShown &&
            !arithmeticActive && !preeditHadCommittedPart && paging.stripPage == 0 && personal.isEmpty() &&
            explicitPin == null && !passwordFieldNow() && PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo)) {
            val move = UserCandidateRanker.get(context).sharedMove(entries.words.asList(), ranking.phraseCode())
            if (move != null) {
                val (from, requested) = move
                val to = if (requested == 0 && entries.words[from].length == 1 &&
                    entries.words.first() in verified && entries.words.first().startsWith(entries.words[from]) &&
                    SingleSyllableChars.exactCharactersIfReady(panelPreedit)?.isEmpty() == true) 1 else requested
                entries.promote(from, to)
            }
        }
        if (local.isEmpty() && !englishMode && !preeditHadCommittedPart && personal.isEmpty() &&
            promotedPhrase == null && !emailShown && !t9EnglishActive() &&
            (entries.ids.firstOrNull() ?: 0) in (auxIndexBase - 999)..auxIndexBase)
            ReadingPresentation.deferOverlongGuess(panelPreedit, entries.words, entries.ids, source::isFavorite,
                SingleSyllableChars::exactCharactersIfReady)
        if (!emailShown && !preeditHadCommittedPart && !passwordFieldNow()) {
            val key = pinCode()
            val first = frame.lookups.pins(key).firstOrNull()
            if (first != null && !HiddenCandidates.isHidden(first) &&
                entries.words.firstOrNull() != first) {
                val fallback = if (NineKeyLocalCandidates.code() != null) -1 else PERSONAL_INDEX_BASE
                entries.replace(CandidateMenuPolicy.promote(entries.words, entries.ids, first, fallback))
            }
        }
        singleInitial
    }

    private fun restoreReadings(
        whole: Boolean, literalInput: Boolean, rankFirstPage: Boolean, personal: List<PinyinCustomPhrase>
    ): Unit = with(source) {
        val firstReading = if (whole) panelPreedit else if (literalInput && verified.isNotEmpty())
            org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
                .readingOf(verified.first(), panelPreedit)?.substringBefore(' ') else null
        if (firstReading != null) {
            val literal = ReadingPresentation.literalSyllable(panelPreedit, entries.words, entries.ids, verified,
                SingleSyllableChars.exactCharactersIfReady(firstReading).orEmpty(), whole,
                { word, _ ->
                    word == explicitPin || isFavorite(word) || personal.any { it.value == word }
                }, { word ->
                    if (frame.full?.pinyinOf(word)?.replace("'", "") == panelPreedit)
                        panelPreedit else null
                })
            entries.replace(literal)
        }
        // Stability and prefix passes may have restored a stale shorter native head.
        // Reuse the original ticket for an existing word so taps consume the right input.
        if (rankFirstPage) {
            // Full readings of any length can outrank a single native prefix.
            val shortExact = if (panelPreedit.length >= 4 && entries.words.firstOrNull()?.length == 1)
                verified.firstOrNull { it.length >= 2 && !HiddenCandidates.isHidden(it) } else null
            (wholePhrase ?: shortExact)?.let { phrase ->
                val head = entries.words.firstOrNull()
                val wrongInitials = head != null && matchingInitials.isNotEmpty() &&
                    head.length == phrase.length && head !in matchingInitials &&
                    (RemainderCandidateFilter.initialsMismatch(head, ranking.phraseCode().replace("'", "").replace(" ", "")) ||
                        (phrase in matchingInitials && frame.full?.pinyinOf(head) == null))
                val compound = head != null && entries.ids.firstOrNull()?.let { it >= 0 } == true &&
                    ExactPhrasePromotion.preferCompound(head, phrase, entries.words, verified) { word ->
                        frame.full?.pinyinOf(word) != null
                    }
                if ((head == null || ((head.length < phrase.length || wrongInitials || compound) && !isFavorite(head))) &&
                    entries.ids.firstOrNull() !in learnedIndices) {
                    entries.replace(ExactPhrasePromotion.promote(entries.words, entries.ids, phrase, PHRASE_INDEX_BASE))
                }
            }
            val full = frame.full
            val ticket = entries.ids.firstOrNull()
            if (full != null && ticket != null && promotedPhrase == null &&
                ticket !in learnedIndices &&
                entries.words.first() != trustedHead && !isFavorite(entries.words.first())) {
                entries.replace(FullSpellingOrder.apply(panelPreedit, entries.words, entries.ids, verified,
                    frame.lookups::words, HiddenCandidates::isHidden))
            }
        }
    }

    private fun checkQuality(
        rankLiteral: Boolean, canCheckSegments: Boolean, rankFirstPage: Boolean, previousCode: String,
    ): StripReadingQuality? = with(source) {
        // Recheck after stable prefix restoration, even when the exact leader is already correct.
        if (rankLiteral || (canCheckSegments && panelPreedit.length in 3..48 &&
                (preeditHadCommittedPart || entries.words.firstOrNull()?.length == 3) && entries.words.size > 2)) {
            StripReadingQuality(panelPreedit, verified, favorites, ranking.auxChipTypes, frame.full).also {
                it.rank(entries, rankLiteral, rankFirstPage, preeditHadCommittedPart,
                    previousCode, queries.sentences::sentenceScores)
                if (rankLiteral) it.checkBackups(entries, mixedTail, mixedWord, mixedReading, mixedPenultimate)
            }
        } else null
    }

    private fun applyCorrections(
        literalInput: Boolean, whole: Boolean, personal: List<PinyinCustomPhrase>,
        arithmeticActive: Boolean, trackSegment: Boolean, rankFirstPage: Boolean
    ): StripCorrections? = with(source) {
        var corrections: StripCorrections? = null
        if (literalInput && !whole && local.isEmpty() && !paging.deepActive && personal.isEmpty() &&
            entries.words.isNotEmpty() && panelPreedit.length in 5..26 &&
            (panelPreedit.first() in "znsmgch" || "wanyi" in panelPreedit) &&
            !passwordFieldNow() && queries.sentenceDecodeEnabled()) {
            corrections = newCorrections()
            corrections.question(entries) { CorrectionPolicy.read(context).near }
        }
        val suggestions = queries.corrections(panelPreedit, trackSegment && !doublePinyin &&
            !arithmeticActive && !preeditHadCommittedPart && corrections?.active != true &&
            !whole && local.isEmpty() && !paging.deepActive && personal.isEmpty() && userFirst == null && explicitPin == null)
        if (suggestions.isNotEmpty()) {
            if (corrections == null) corrections = newCorrections()
            corrections.apply(entries, suggestions, rankFirstPage, matchingInitials, trustedHead)
        }
        corrections
    }

    private fun dropAccidentalEcho(): Unit = with(source) {
        // A duplicated keystroke can also produce a native fragment plus an echo of
        // its last character. Discard only that unverified echo, never a real reduplication.
        val echoLeader = entries.words.firstOrNull()
        if (echoLeader != null && echoLeader.length >= 2 && local.isEmpty() && panelPreedit.length in 5..32 &&
            !englishMode && !preeditHadCommittedPart && !paging.deepActive &&
            panelPreedit.indices.any { it > 0 && panelPreedit[it] == panelPreedit[it - 1] }) {
            val leader = echoLeader
            val echo = leader + leader.last()
            val index = entries.words.indexOf(echo)
            if (index > 0 && entries.ids[index] >= 0 && echo !in verified && !isFavorite(echo) &&
                echo != userFirst && echo != explicitPin && echo != promotedPhrase &&
                !org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.has(echo) &&
                frame.full?.readyWordLookup()?.invoke(echo) != true &&
                CorrectionPolicy.read(context).spelling &&
                AdaptiveCorrection.accidentalEcho(panelPreedit, leader, echo, RemainderCandidateFilter.pinyinOf(leader))) {
                entries.removeAt(index)
                val earlier = grid.defer
                grid.defer = { word -> word == echo || earlier?.invoke(word) == true }
                grid.code = panelPreedit
            }
        }
    }

    private fun orderBackups(
        rankFirstPage: Boolean, questionActive: Boolean, whole: Boolean,
        literalInput: Boolean, personal: List<PinyinCustomPhrase>
    ): Unit = with(source) {
        // Resolve the visible backups once after segment, context and question reranking.
        if (rankFirstPage && !doublePinyin && !questionActive) {
            if (entries.words.isNotEmpty() && (entries.words[0] in verified || entries.ids[0] in generatedIndices) &&
                panelPreedit.length in 5..40 && panelPreedit.all { it in 'a'..'z' }) {
                val confirmed = verified + packedReadings
                entries.detach()
                ReadingPresentation.preferUsableBackups(entries.words, entries.ids, confirmed, generatedIndices,
                    source::isFavorite) { word ->
                    RemainderCandidateFilter.pinyinOf(word)?.let { it.isNotEmpty() && panelPreedit.startsWith(it) } == true
                }
            }
        }
        if ((whole || (literalInput && panelPreedit == "a")) && !doublePinyin && !paging.deepActive && local.isEmpty() &&
            personal.isEmpty() && userFirst == null && explicitPin == null &&
            entries.words.size > 1 && !isFavorite(entries.words.first()) && paging.stripPage == 0) {
            val choices = entries.words.asList()
            val repeated = if (PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo))
                UserCandidateRanker.get(context).repeatedSelection(panelPreedit, choices.filter { it.length == 1 })
            else null
            val preferred = ReadingContext.syllableHead(panelPreedit, choices, repeated, queries.contextPreviousText)
            val slot = if (preferred == null) -1 else entries.words.indexOf(preferred)
            if (slot > 0) entries.promote(slot, 0)
        }
        if (rankFirstPage && !doublePinyin) {
            if (queries.preferPhraseEnabled() && panelPreedit.length >= 4 &&
                entries.words.firstOrNull()?.length == 1 && !isFavorite(entries.words.first())) {
                val complete = CommonPhrases.lookup(panelPreedit).firstOrNull {
                    it.length > 1 && !HiddenCandidates.isHidden(it)
                } ?: verified.firstOrNull { it.length >= 2 && !HiddenCandidates.isHidden(it) }
                if (complete != null)
                    entries.replace(ExactPhrasePromotion.promote(entries.words, entries.ids, complete, PHRASE_INDEX_BASE))
            }
            val alternative = when (panelPreedit) {
                "nani" -> "纳尼"
                else -> ExactPhrasePromotion.neighborParticle(panelPreedit)?.takeIf {
                    CorrectionPolicy.read(context).near
                }?.also { neighbor = it }
            }
            if (alternative != null && !HiddenCandidates.isHidden(alternative) && entries.words.isNotEmpty()) {
                entries.replace(ExactPhrasePromotion.placeAlternative(entries.words, entries.ids, alternative) { word, id ->
                    isFavorite(word) || id in learnedIndices
                })
            }
            val page = FullSpellingOrder.finish(panelPreedit, entries.words, entries.ids, verified, packedReadings,
                { word, id -> isFavorite(word) },
                RemainderCandidateFilter::pinyinOf)
            if (page.deferred.isNotEmpty()) {
                val prior = grid.defer
                val deferred = page.deferred
                grid.defer = { it in deferred || prior?.invoke(it) == true }
                grid.code = panelPreedit
            }
            entries.replace(page.words, page.ids)
            val pair = priorityPair
            if (pair != null && entries.words.firstOrNull() == pair.first &&
                !HiddenCandidates.isHidden(pair.second) && isCommonIndex(priorityTicket)) {
                if (pair.second !in entries.words) entries.insert(entries.words.size, pair.second, priorityTicket)
                ReadingPresentation.reserveBackup(pair.second, entries.words, entries.ids, source::isFavorite)
            }
        }
        // Only propose the alternate when no exact phrase or reserved slot owns this row.
        if (rankFirstPage && !doublePinyin && frame.primaryPath != null && frame.full != null &&
            verified.isEmpty() && packedReadings.isEmpty() && priorityPair == null &&
            personal.isEmpty() && userFirst == null && explicitPin == null && entries.words.size >= 2 &&
            (0..1).none { i -> isFavorite(entries.words[i]) || entries.ids[i] in learnedIndices }) {
            val alternative = PhraseAlternative.lookup(requireNotNull(frame.primaryPath), entries.words[0], frame.full)
            if (alternative != null && !HiddenCandidates.isHidden(alternative)) {
                val at = entries.words.indexOf(alternative)
                if (at == -1) entries.insert(1, alternative, PHRASE_ALTERNATIVE_INDEX)
                else if (at > 1) entries.promote(at, 1)
            }
        }
    }

    private fun newCorrections() = with(source) {
        StripCorrections(panelPreedit, verified, favorites, ranking.auxChipTypes,
            frame.full, frame.lookups, promotedPhrase).also { it.defer = grid.defer }
    }

    class Result(
        val segmentWeak: ((String) -> Boolean)?,
        val reserved: Boolean,
        val verified: List<String>,
        val canFocus: Boolean,
        val literalInput: Boolean,
        val rankFirstPage: Boolean,
        val slots: SelectionSlots?,
    )

    fun finish(
        arithmeticActive: Boolean,
        stableStrip: StableStrip,
        continuation: SegmentContinuation,
        engineBaseTexts: Array<String>,
        previousCode: String,
        pinCode: () -> String,
        candidateText: (Int, String) -> String,
        visibleCount: () -> Int,
    ): Result = with(source) {
        val personal = placePersonal(arithmeticActive)
        placeContractions()
        stabilize(personal, stableStrip, engineBaseTexts, visibleCount)
        val trackSegment = updateSegment(continuation)
        val singleInitial = restorePersonalOrder(personal, arithmeticActive, pinCode)
        val literalInput = trackSegment && !preeditHadCommittedPart && placeholder == null
        val whole = literalInput && SingleSyllableChars.preferLiteralReading(panelPreedit)
        // Shared eligibility keeps partial selections, user choices and deep pages
        // out of the automatic full-reading passes.
        val canCheckSegments = trackSegment && placeholder == null && local.isEmpty() && !paging.deepActive &&
            personal.isEmpty() && userFirst == null && explicitPin == null
        val rankLiteral = canCheckSegments && !preeditHadCommittedPart && !whole
        val rankFirstPage = rankLiteral && paging.stripPage == 0
        restoreReadings(whole, literalInput, rankFirstPage, personal)
        val quality = checkQuality(rankLiteral, canCheckSegments, rankFirstPage, previousCode)
        grid.code = panelPreedit
        grid.reject = quality?.reject
        grid.defer = quality?.defer
        var segmentWeak = quality?.weakSegment

        // Only request corrections when eligible. Passing false also cancels an older query.
        var corrections = applyCorrections(literalInput, whole, personal, arithmeticActive, trackSegment, rankFirstPage)
        var questionActive = corrections?.active == true
        if (corrections != null) grid.defer = corrections.defer
        dropAccidentalEcho()
        // A two-key syllable must not be interpreted as two initials by the
        // full-pinyin correction layer. Keep native click indices with the words.
        if (doublePinyin && panelPreedit.isNotEmpty() && !emailShown && !arithmeticActive) {
            entries.replace(DoublePinyinStrip.nativeChoices(engineTexts, engineIndices, committedWord))
            grid.defer = null
            grid.code = ""
            segmentWeak = null
        }
        orderBackups(rankFirstPage, questionActive, whole, literalInput, personal)

        // Restore user slots last, with live engine indices from this revision.
        val reserved = corrections?.reserve(entries, grid.defer) == true
        if (reserved) {
            if (placeholder != null) lastCode = panelPreedit
            questionActive = true
            grid.defer = corrections?.defer
        }
        if (rankLiteral && !doublePinyin && !arithmeticActive &&
            panelPreedit.endsWith("ma") && (corrections != null || queries.sentenceDecodeEnabled())) {
            if (corrections == null) corrections = newCorrections()
            if (corrections.offerPlace(entries, grid.defer) {
                    org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon.knownPlace(it)
                }) {
                questionActive = true
                grid.defer = corrections.defer
            }
        }
        // Insert before slicing every page. Removing a slot on page two skips a native word.
        val operator = if (trackSegment && !preeditHadCommittedPart && !doublePinyin &&
            !paging.deepActive && local.isEmpty() && personal.isEmpty() && !arithmeticActive)
            MathSymbolSuggestions.find(panelPreedit)?.takeUnless { HiddenCandidates.isHidden(it.symbol) }
        else null
        if (operator != null) {
            if (placeholder != null) lastCode = panelPreedit
            // Keep common two-syllable homophones (称号, 建好) and explicit user choices.
            val name = operator.name.takeIf { it.length >= 3 && userFirst == null && explicitPin == null &&
                !HiddenCandidates.isHidden(it) && entries.words.firstOrNull()?.let(source::isFavorite) != true }
            entries.offerMathSymbol(operator.symbol, name)
        }
        val slots = if ((rankFirstPage || operator != null) && !doublePinyin && !arithmeticActive &&
            PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo))
            UserCandidateRanker.get(context).selectionSlots(lastCode) {
                it in entries.words || it in texts
            } else null
        // Resolve aliases against the entire spelling index, not just the frequent phrases.
        if (canCheckSegments && !doublePinyin && !preeditHadCommittedPart && paging.stripPage == 0 &&
            panelPreedit.length in 4..40 && !arithmeticActive) {
            val key = org.fcitx.fcitx5.android.data.lexicon.canonicalPinyin(panelPreedit)
            if (key != panelPreedit || texts.any { PinyinSpill.matches(it, panelPreedit) }) {
                ranking.recoverReading(entries, key, frame)
            }
        }
        if (slots != null) entries.restoreSelections(slots.first, slots.visible, texts, nativeIndices, HiddenCandidates::isHidden)
        else if (rankFirstPage && !doublePinyin && !arithmeticActive) {
            val exact = verified.singleOrNull()
            if (corrections == null && exact != null && exact.length >= 4 && exact != entries.words.firstOrNull())
                corrections = newCorrections()
            corrections?.preferComplete(entries, matchingInitials, trustedHead)
            if (reserved && entries.words.size >= 3 && personal.isEmpty()) {
                corrections?.pairVisibleQuestions(entries, CandidateChipBudget.minChipCountOf(entries.words.first()))
            }
        }
        // The literal-syllable and stable passes can move a semantic emoji
        // behind every Han character. Retain the original commit ticket.
        if (literalInput && !doublePinyin && !paging.deepActive && paging.stripPage == 0 &&
            personal.isEmpty() && !passwordFieldNow()) {
            val index = entries.ids.indexOf(emojiAuxIndex)
            val slot = if (slots?.visible != null || reserved || operator != null) 2 else 1
            if (index > slot) entries.promote(index, slot)
        }
        // Late spelling, personal and stable-strip promotions can introduce new words.
        if (!englishMode && !doublePinyin && !t9EnglishActive() && local.isEmpty())
            entries.removeSpills(panelPreedit)
        entries.removeHidden()
        if (NineKeyScript.isTraditional && !englishMode && !t9EnglishActive() && local.isEmpty()) {
            entries.dedupeMixedScript(candidateText)
        }
        if (rankFirstPage && !doublePinyin && !arithmeticActive && !emailShown &&
            slots?.first == null && entries.words.firstOrNull()?.length == 1) {
            FullSpellingOrder.restoreWholeHead(panelPreedit, entries, verified, packedReadings,
                slots?.visible, source::isFavorite, RemainderCandidateFilter::pinyinOf)
        }
        // Resolve the same short ambiguity after every asynchronous refresh, using this
        // page's live tickets. Never move a prefix or correction ahead of an exact reading.
        if ((priorityPair != null || neighbor != null) && rankFirstPage && !doublePinyin &&
            !arithmeticActive && !emailShown && slots?.first == null && operator == null &&
            verified.isEmpty() && (priorityPair != null || packedReadings.isEmpty()) &&
            entries.words.size > 1 && !passwordFieldNow() && !isFavorite(entries.words[0]) &&
            entries.ids[0] !in learnedIndices && (!reserved || entries.ids[0] !in (ADAPTIVE_INDEX_BASE - 1)..ADAPTIVE_INDEX_BASE)) {
            val head = entries.words[0]
            val previous = queries.contextPreviousText
            val pair = priorityPair
            val preferred = if (pair != null && (head == pair.first || head == pair.second))
                ReadingContext.initialLeader(panelPreedit, pair.first, pair.second, previous)
            else neighbor?.takeIf { ReadingContext.preferNeighbor(head, it, previous) }
            if (preferred != null && head != preferred) {
                val position = entries.words.indexOf(preferred)
                if (position > 0) entries.promote(position, 0)
            }
        }
        if (literalInput && !doublePinyin && !arithmeticActive && !emailShown && !englishMode &&
            paging.stripPage == 0 && !paging.deepActive && local.isEmpty() && personal.isEmpty() &&
            slots?.first == null && userFirst == null && explicitPin == null && operator == null &&
            entries.words.size > 1 && !isFavorite(entries.words[0])) {
            if (panelPreedit == "nani" && entries.words[0] == "那你" && entries.ids[0] !in learnedIndices) {
                val pair = ReadingContext.orderedPair(panelPreedit, CommonPhrases.lookup(panelPreedit),
                    queries.contextPreviousText, null)
                val slot = entries.words.indexOf("纳尼")
                if (slot > 0 && pair.firstOrNull() == "纳尼") entries.promote(slot, 0)
            }
            val at = WaitingPrefix.preferred(panelPreedit, entries.words, entries.ids, { stem, word ->
                word in org.fcitx.fcitx5.android.input.candidates.CommonReadings.current.exactWords(stem) ||
                    word in frame.lookups.words(stem) || RemainderCandidateFilter.pinyinOf(word) == stem
            }, { head ->
                head in verified || head in packedReadings || head in matchingInitials ||
                    head == mixedTail || head == mixedWord || head == trustedHead ||
                    org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.has(head) ||
                    frame.full?.pinyinOf(head) != null
            }, engineTexts, engineIndices)
            if (at > 0) {
                // A correction can shadow a native prefix with a full-commit ticket.
                // Restore the prefix ticket for this engine frame before moving it.
                entries.ids[at] = engineIndices[engineTexts.indexOf(entries.words[at])]
                entries.promote(at, 0)
            }
        }
        val finalTexts = entries.words
        if (trackSegment && !preeditHadCommittedPart)
            continuation.update(panelPreedit, "", finalTexts.firstOrNull())
        Result(
            segmentWeak, reserved, verified,
            canFocus = slots == null && !questionActive && singleInitial == null &&
                personal.isEmpty() && local.isEmpty(),
            literalInput = literalInput, rankFirstPage = rankFirstPage, slots = slots
        )
    }

    fun selectVisibleBackups(
        page: StripEntries, result: Result, engineBaseTexts: Array<String>, engineBaseIndices: IntArray
    ): Unit = with(source) {
        val slots = result.slots
        val reserved = result.reserved
        // Adaptive spelling chips also set questionActive. They must not bypass
        // backup checks when the original full reading still owns the first slot.
        if (result.literalInput && !doublePinyin && !paging.deepActive && paging.stripPage == 0 &&
            page.words.size >= 3 && (page.words.first() in verified || page.words.first() == swappedHead)) {
            val full = frame.full
            val keep = org.fcitx.fcitx5.android.input.candidates.BackupPriority.compoundSlots(
                panelPreedit.replace("'", "").replace(" ", ""), page.words, verified,
                { i ->
                    val id = page.ids[i]
                    (reserved && id in (ADAPTIVE_INDEX_BASE - 1)..ADAPTIVE_INDEX_BASE) ||
                        id == MATH_SYMBOL_INDEX || id == MATH_NAME_INDEX || id in learnedIndices ||
                        id <= PERSONAL_INDEX_BASE || id in (QUESTION_INDEX_BASE - 1)..QUESTION_INDEX_BASE ||
                        page.words[i] == userFirst ||
                        page.words[i] == explicitPin || page.words[i] == slots?.first ||
                        page.words[i] == slots?.visible || isFavorite(page.words[i])
                },
                { w -> full?.pinyinOf(w) ?: RemainderCandidateFilter.pinyinOf(w) },
                { w -> full?.pinyinOf(w) != null || org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.has(w) ||
                    org.fcitx.fcitx5.android.input.candidates.CandidateQuality.supported(w) },
                repairedInitial = page.words.first() == swappedHead)
            if (keep != null) page.select(keep)
        }
        if (result.rankFirstPage && !doublePinyin && page.words.size == 1 && page.words[0] in verified) {
            val stem = org.fcitx.fcitx5.android.input.candidates.BackupPriority.stemTicket(
                page.words[0], engineBaseTexts, engineBaseIndices, HiddenCandidates::isHidden)
            if (stem != null) page.insert(page.words.size, engineBaseTexts[stem], engineBaseIndices[stem])
        }
    }
}
