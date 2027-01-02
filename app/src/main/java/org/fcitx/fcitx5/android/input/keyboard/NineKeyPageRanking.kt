/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.ranking.LearnedCandidateScoring.SelectionSlots
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.CandidateQuality
import org.fcitx.fcitx5.android.data.pinyin.MathSymbolSuggestions
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyChoicePolicy
import org.fcitx.fcitx5.android.input.candidates.NineKeyExactReading
import org.fcitx.fcitx5.android.input.candidates.NineKeyPrefixChoices
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeyWholeWord
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.fcitx.fcitx5.android.input.preedit.NineKeySyllableEditor

/** Per-publication ranking. The keyboard owns a single set of callbacks and never retains this pass. */
internal class NineKeyPageRanking(
    private val host: Host,
    private val recall: NineKeyRecall,
    private val hints: NineKeyHints,
    private val words: NineKeySentenceWords,
    private val strip: NineKeyStrip,
    private val spelling: NineKeySpellings,
    private val preedit: NineKeyPreedit,
    private val pickedInitials: String?,
    private val pickedReading: String?,
    private val pickedSegmentation: NineKeySegmenter.Segmentation?,
    private val localSyllableOverride: List<String>?,
    private val lastCommittedWord: String?,
    private val contextScoringOn: Boolean,
) {
    class Host(
        val session: NineKeySessionBuffer,
        val hiddenWords: () -> Set<String>,
        val readingDigits: (String) -> String,
        val corrections: (String, Boolean) -> List<AdaptiveCorrection.Hit>,
        val currentLearningSession: () -> Long?,
        val pinnedWords: (String) -> List<String>,
        val orderPinned: (String, List<String>) -> List<String>,
        val filterWords: (List<String>) -> List<String>,
        val isHidden: (String) -> Boolean,
        val sharedMove: (List<String>, String) -> Pair<Int, Int>?,
        val selectionSlots: (String, (String) -> Boolean) -> SelectionSlots?,
        val literalFallback: (String, String?) -> List<String>,
    )

    private val buffer = recall.buffer
    private val session get() = host.session

    class RankedPage(
        val narrowed: Boolean,
        val focusedTail: Boolean,
        val carried: NineKeyPrefixChoices.Continuation?,
        val added: List<AdaptiveCorrection.Hit>,
        val operator: MathSymbolSuggestions.Entry?,
        val rejected: Set<String>,
        val publishedChips: List<NineKeySegmentedCandidates.Chip>,
        val orderedPublished: List<String>,
        val peerReading: String?,
        val broadPool: Boolean,
        val useQuality: Boolean,
        val hasExactChars: Boolean,
    )

    fun rank(): RankedPage {
        val choices = exactChoices()
        val grid = arrangeGrid(choices)
        val assembly = assemble(choices, grid)
        val quality = applyQuality(choices, grid, assembly)
        val peers = rankPeers(choices, grid, assembly, quality)
        val page = resolveSpans(grid, assembly, quality, peers)
        val broadPool = page.orderedPublished === quality.corrected && quality.hits.isEmpty() && quality.qualityOrder == null &&
            !assembly.focusedTail && grid.unchangedGrid && choices.prefixes.isEmpty() && spelling.shortcuts.isEmpty() &&
            choices.exactChars.isEmpty() && spelling.common.words.isEmpty() && choices.alternatives.isEmpty()
        val useQuality = quality.qualityOrder != null
        val hasExactChars = choices.exactChars.isNotEmpty()
        return RankedPage(
            choices.narrowed, assembly.focusedTail, assembly.carried, quality.added, page.operator,
            page.rejected, page.publishedChips, page.orderedPublished, page.peerReading, broadPool, useQuality,
            hasExactChars,
        )
    }

    private class ExactChoices(
        val exactChars: List<String>,
        val narrowed: Boolean,
        val alternatives: List<String>,
        val prefixes: List<NineKeySegmentedCandidates.Chip>,
        val alternate: String?,
        val orderedChoices: List<String>,
    )

    private fun exactChoices(): ExactChoices {
        // The initials path can fill the entire strip even when the visible spelling is
        // a complete syllable. Resolve that syllable independently of abbreviation quotas.
        val exactChars = preedit.preview?.takeIf {
            buffer.length >= 2 && it.all { c -> c in 'a'..'z' } && NineKeyCandidateRules.encodeDigits(it) == buffer
        }?.let { SingleSyllableChars.exactCharactersIfReady(it) }
            ?.let { chars ->
                val hidden = host.hiddenWords()
                chars.filterNot { it in hidden }
            }.orEmpty()
        val narrowed = recall.pickedSeg != null && exactChars.isNotEmpty()
        val alternatives = if (spelling.selectedKey == null && pickedSegmentation == null && preedit.overrideText == null) {
            SingleSyllableChars.otherReadings(buffer, preedit.preview).filterNot(host.hiddenWords()::contains)
        } else emptyList()
        val prefixes = if (preedit.overrideText != null && preedit.overrideText.contains(' ')) {
            // The spelling is locked. Offer only the selected first syllable as a partial
            // commit, never another whole word from a colliding digit bucket.
            NineKeyPrefixChoices.chips(buffer, preedit.overrideText, spelling.preliminary.firstOrNull(), host.hiddenWords(),
                spelling.shortcutWords, SingleSyllableChars::exactCharactersIfReady) { emptyList() }
        } else if (spelling.selectedKey == null && pickedSegmentation == null && preedit.overrideText == null &&
            exactChars.isEmpty() && buffer.length >= 3 && spelling.preliminary.isNotEmpty()) {
            val lead = spelling.preliminary.first()
            val mixedReading = if (lead in spelling.common.abbreviated && buffer.length >= 5)
                recall.commonIndex.previewSpelling(lead, buffer) else null
            NineKeyPrefixChoices.chips(buffer, mixedReading ?: preedit.preview, lead, host.hiddenWords(),
                spelling.shortcutWords, SingleSyllableChars::exactCharactersIfReady, recall.commonIndex::exactWords).ifEmpty {
                val hidden = host.hiddenWords()
                spelling.preliminary.asSequence().take(4).map { word ->
                    NineKeyPrefixChoices.partial(buffer, word, recall.syllables, hidden,
                        spelling.shortcutWords, SingleSyllableChars::exactCharactersIfReady)
                }.firstOrNull { it.isNotEmpty() }.orEmpty()
            }.ifEmpty {
                if (hints.literalLabel == null || recall.explicitFilter != null || pickedInitials != null ||
                    spelling.preliminary.any { it != hints.literalLabel }) emptyList()
                else NineKeyPrefixChoices.undecoded(buffer, recall.syllables, host.hiddenWords(), spelling.shortcutWords,
                    SingleSyllableChars::exactCharactersIfReady)
            }
        } else emptyList()
        val primary = NineKeyExactReading.prioritize(exactChars, spelling.combinedWords, narrowed)
        val partials = NineKeyPrefixChoices.merge(primary, prefixes)
        val diversified = NineKeyExactReading.diversify(partials, alternatives)
        val conversational = if (preedit.lockedReading || buffer.length == 1) diversified
            else NineKeyExactReading.conversational(diversified, alternatives)
        // The single-syllable diversification pass can move a full homophone
        // off screen. Resolve the actual spelling, not another T9 collision.
        val alternate = if (spelling.selectedKey == null && pickedSegmentation == null && preedit.overrideText == null &&
            !narrowed && exactChars.isNotEmpty() && preedit.preview != null) {
            recall.commonIndex.exactWords(preedit.preview).firstOrNull { it.length == 2 && it !in host.hiddenWords() }
        } else null
        val choices = if (alternate != null) {
            NineKeyExactReading.withAlternate(conversational, alternate)
        } else if (preedit.lockedReading || narrowed || (exactChars.isNotEmpty() && buffer.length >= 4)) conversational
            else NineKeyPrefixChoices.reserve(
                conversational, spelling.common, exactChars.isNotEmpty(), spelling.initialLeader ?: strip.previousLeader, alternatives.size, buffer.length
            )
        val orderedChoices = if (choices === spelling.combinedWords) spelling.preliminary else
            UserShortcutIndex.insert(
                host.orderPinned(buffer, choices), spelling.shortcuts
            )
        return ExactChoices(
            exactChars, narrowed, alternatives, prefixes, alternate, orderedChoices,
        )
    }

    private class RankedGrid(
        val freeReading: Boolean,
        val tail: List<String>,
        val available: Boolean,
        val unclaimed: Boolean,
        val presentation: List<String>,
        val longPairs: List<String>,
        val verifiedPrefixes: List<NineKeySegmentedCandidates.Chip>,
        val unchangedGrid: Boolean,
    )

    private fun arrangeGrid(
        choices: ExactChoices,
    ): RankedGrid {
        val freeReading = spelling.selectedKey == null && pickedSegmentation == null && preedit.overrideText == null &&
            localSyllableOverride == null
        val supplement = freeReading && buffer.length in 2..6
        val longTail = freeReading && buffer.length in 7..8 && !choices.narrowed && !preedit.lockedReading && spelling.common.gridOnly.isNotEmpty()
        val tail = if (supplement || longTail) recall.commonIndex.extraInitials(buffer, choices.orderedChoices, host.hiddenWords(), spelling.common.gridOnly)
            else emptyList()
        val expandedChoices = if (tail.isEmpty()) choices.orderedChoices else choices.orderedChoices + tail
        val withMixed = if (supplement && !choices.narrowed && !preedit.lockedReading)
            recall.commonIndex.reserveMixed(buffer, expandedChoices, host.hiddenWords()) else expandedChoices
        val reserve = if (supplement && !choices.narrowed && !preedit.lockedReading && spelling.shortcuts.isEmpty() &&
            buffer.length <= 3 && host.pinnedWords(buffer).isEmpty()) {
            recall.commonIndex.gridInitials(buffer, withMixed, host.hiddenWords(), recall.lexicon?.rankedInitials.orEmpty())
        } else emptyList()
        val withInitials = if (reserve.isEmpty()) withMixed else
            NineKeyChoicePolicy.reserveLearned(withMixed, reserve, limit = reserve.size)
        spelling.shortcutWords.addAll(reserve)
        val rankedPublished = if (supplement && !choices.narrowed && spelling.learnedShortcuts.isNotEmpty())
            NineKeyChoicePolicy.reserveLearned(withInitials, spelling.learnedShortcuts) else withInitials
        if (rankedPublished !== withInitials) spelling.shortcutWords.addAll(spelling.learnedShortcuts)
        val available = !choices.narrowed && host.pinnedWords(buffer).isEmpty()
        val unclaimed = available && !preedit.lockedReading && spelling.shortcuts.isEmpty() && spelling.learnedShortcuts.isEmpty()
        val (presentation, longPairs, verifiedPrefixes, unchangedGrid) =
            NineKeyGridRanking(recall.commonIndex, recall.fullReading, host.hiddenWords).arrange(
                buffer, rankedPublished, spelling.common, choices.prefixes, spelling.shortcutWords, strip.previousLeader, strip.wholeLeader,
                pickedInitials, NineKeyGridRanking.Eligibility(
                    retainMixed = available && !preedit.lockedReading && preedit.overrideText == null,
                    supplementGrid = unclaimed && supplement,
                    longPairs = available && (!preedit.lockedReading || pickedInitials?.length == 6) &&
                        pickedReading == null && recall.pickedSeg == null && preedit.overrideText == null &&
                        words.learnedLeader == null && spelling.shortcuts.isEmpty(),
                    mixedPrefixes = unclaimed,
                ),
            )
        return RankedGrid(
            freeReading, tail, available, unclaimed, presentation, longPairs, verifiedPrefixes, unchangedGrid,
        )
    }

    private class AssembledPage(
        val carried: NineKeyPrefixChoices.Continuation?,
        val move: Pair<Int, Int>?,
        val assembledWords: List<String>,
        val assembledChips: List<NineKeySegmentedCandidates.Chip>,
        val focusedTail: Boolean,
    )

    private fun assemble(
        choices: ExactChoices,
        grid: RankedGrid,
    ): AssembledPage {
        val carried = session.continuation?.takeIf {
            val selectedContinuation = hints.continuationHint != null && pickedInitials == hints.continuationHint &&
                recall.pickedSeg == null && pickedReading == null && it.word in hints.selectedMixed
            buffer == session.digits && (!preedit.lockedReading || selectedContinuation) && !choices.narrowed &&
                preedit.overrideText == null && it.word !in host.hiddenWords()
        }
        val withContinuation = if (carried == null) {
            if (preedit.lockedReading || choices.narrowed || preedit.overrideText != null || spelling.learnedShortcuts.isNotEmpty() ||
                host.pinnedWords(buffer).isNotEmpty()
            ) grid.presentation else recall.commonIndex.restoreEvidence(grid.presentation, spelling.common)
        } else {
            spelling.shortcutWords.add(carried.word)
            val promoted = listOf(carried.word) + grid.presentation.filterNot { it == carried.word }
            UserShortcutIndex.insert(
                host.orderPinned(buffer, promoted), spelling.shortcuts
            )
        }
        val visible = host.filterWords(withContinuation)
        val recalledWords = if (buffer.length >= 5 && carried == null && grid.unclaimed && preedit.overrideText == null) {
            val completion = recall.commonIndex.longCompletion(buffer, grid.longPairs, visible.firstOrNull())
            recall.commonIndex.orderAlternatives(visible, completion, spelling.common, spelling.shortcutWords)
        } else visible
        val move = if (carried == null && !preedit.lockedReading && !choices.narrowed && spelling.shortcuts.isEmpty() && preedit.overrideText == null &&
            host.currentLearningSession() != null && host.pinnedWords(buffer).isEmpty())
            host.sharedMove(recalledWords, buffer)?.takeUnless { (from, to) ->
                to == 0 && choices.exactChars.isEmpty() && spelling.common.prefixOnly(recalledWords[from])
            } else null
        choices.alternate?.let(spelling.shortcutWords::add)
        spelling.shortcutWords.addAll(grid.tail)
        spelling.shortcutWords.addAll(choices.alternatives)
        val (assembledWords, assembledChips, focusedTail) = NineKeyPublication.assemble(
            buffer, recalledWords, move, hints.literalLabel, recall.commonIndex,
            grid.freeReading && !choices.narrowed && !preedit.lockedReading && spelling.shortcuts.isEmpty() && grid.available,
            host.hiddenWords(), spelling.shortcutWords, carried?.word,
            NineKeyPublication.Sources(grid.verifiedPrefixes, choices.prefixes, strip.combinedSegments, grid.longPairs, choices.exactChars,
                if (carried == null) emptySet() else
                    (host.pinnedWords(buffer) + spelling.learnedShortcuts + spelling.shortcuts.map { it.value }).toSet())
        )
        return AssembledPage(
            carried, move, assembledWords, assembledChips, focusedTail,
        )
    }

    private class QualityPass(
        val peers: List<String>,
        val spellings: List<String>,
        val allSegmentChips: List<NineKeySegmentedCandidates.Chip>,
        val qualityOrder: IntArray?,
        val hits: List<AdaptiveCorrection.Hit>,
        val corrected: List<String>,
        val added: List<AdaptiveCorrection.Hit>,
    )

    private fun applyQuality(
        choices: ExactChoices,
        grid: RankedGrid,
        assembly: AssembledPage,
    ): QualityPass {
        // A late automatic segment can duplicate a complete reading. Keep one
        // full-run ticket for that label. Explicit segment choices stay untouched.
        val peers = ArrayList<String>(8)
        val spellings = ArrayList<String>(8)
        if (grid.freeReading && grid.available && !assembly.focusedTail && assembly.carried == null && buffer.length in 4..6 &&
            spelling.shortcuts.isEmpty() && choices.exactChars.isEmpty() && NineKeySyllableEditor.activeIndex < 0) {
            recall.lexicon?.full?.appendExact(buffer, peers, spellings, max = 8)
        }
        val allSegmentChips = if (peers.isEmpty()) assembly.assembledChips else assembly.assembledChips.filterNot {
            it.word.length == 2 && it.word in peers && host.readingDigits(it.word) == buffer
        }
        val qualityOrder = if (grid.freeReading && !choices.narrowed && !preedit.lockedReading && !assembly.focusedTail &&
            assembly.carried == null && assembly.move == null &&
            words.frequentExact.isNotEmpty() && host.pinnedWords(buffer).isEmpty()) {
            CandidateQuality.order(
                assembly.assembledWords, words.frequentExact,
                { assembly.assembledWords[it] in words.dpSentences && assembly.assembledWords[it] !in words.baseWords },
                { assembly.assembledWords[it] in words.baseWords },
                { assembly.assembledWords[it] in spelling.learnedShortcuts || assembly.assembledWords[it] in spelling.shortcutWords ||
                    allSegmentChips.any { chip -> chip.word == assembly.assembledWords[it] } })
        } else null
        val qualityRanked = qualityOrder?.map { assembly.assembledWords[it] } ?: assembly.assembledWords
        val balanced = if (buffer.length == 4 && grid.freeReading && grid.unclaimed && !assembly.focusedTail &&
            assembly.carried == null && assembly.move == null)
            recall.commonIndex.balanceFourDigits(buffer, qualityRanked, spelling.common) { word ->
                allSegmentChips.any { it.word == word }
            } else qualityRanked
        // Corrections consume the entire digit run. Never reinterpret a
        // segment chip, a literal label or an existing native word as one.
        val hits = host.corrections(buffer, grid.freeReading && grid.available && spelling.shortcuts.isEmpty() &&
            !assembly.focusedTail && assembly.carried == null && NineKeySyllableEditor.activeIndex < 0 && strip.formatChips.isEmpty())
        val (corrected, added) = NineKeyCorrections.merge(buffer, balanced, hits,
            blocked = { word -> host.isHidden(word) || word == hints.literalLabel ||
                allSegmentChips.any { it.word == word } },
            protected = { head -> assembly.move != null || !grid.unclaimed || strip.wholeLeader != null || words.frequentExact.isNotEmpty() ||
                spelling.common.abbreviated.isNotEmpty() || head in spelling.shortcutWords || host.readingDigits(head) == buffer ||
                (allSegmentChips.any { it.word == head } &&
                    !(buffer.length >= 12 && head.length == 1 && hits.firstOrNull()?.strong == true &&
                        hits.first().word.length >= 4 && !hits.first().abbreviated)) })
        return QualityPass(
            peers, spellings, allSegmentChips, qualityOrder, hits, corrected, added,
        )
    }

    private class ContextualWords(
        val peer: Pair<String, String>?,
        val contextual: List<String>,
    )

    private fun rankPeers(
        choices: ExactChoices,
        grid: RankedGrid,
        assembly: AssembledPage,
        quality: QualityPass,
    ): ContextualWords {
        // Reserve after grid, continuation, quality and correction merges. Earlier
        // promotions alone are lost when the visible rows are assembled again.
        val verified = if (recall.lexicon != null && grid.available && buffer.length in 2..6 &&
            !assembly.focusedTail && assembly.carried == null && assembly.move == null && words.learnedLeader == null &&
            spelling.learnedShortcuts.isEmpty() && spelling.shortcuts.isEmpty() && pickedReading == null &&
            recall.pickedSeg == null && preedit.overrideText == null && localSyllableOverride == null &&
            NineKeySyllableEditor.activeIndex < 0 && (pickedInitials != null || (grid.freeReading && !preedit.lockedReading))) {
            NineKeyCandidateRules.confirmedInitials(recall.lexicon, buffer)?.takeIf { word ->
                !host.isHidden(word) && word != hints.literalLabel && word !in host.hiddenWords() &&
                    quality.allSegmentChips.none { it.word == word } && quality.added.none { it.word == word } &&
                    (pickedInitials == null || recall.commonIndex.initialsOf(word, buffer) == pickedInitials)
            }
        } else null
        val reserved = if (verified == null) quality.corrected else
            NineKeyWholeWord.reserveInitials(quality.corrected, verified, pickedInitials != null)
        val rankedPeers = if (grid.freeReading && grid.unclaimed && !assembly.focusedTail && assembly.carried == null &&
            (assembly.move == null || spelling.common.prefixOnly(reserved.firstOrNull())) &&
            choices.exactChars.isEmpty() &&
            NineKeySyllableEditor.activeIndex < 0) {
            val whole = spelling.common.completePrefix(reserved) { word -> quality.allSegmentChips.any { it.word == word } }
            if (buffer.length in 4..6 && !spelling.common.contextual && whole.firstOrNull() in spelling.common.exact &&
                whole.first().length == 2 && recall.lexicon != null && assembly.move == null) {
                NineKeyWholeWord.keepPeers(whole, quality.peers) { word -> quality.allSegmentChips.any { it.word == word } }
            } else whole
        } else reserved
        // A repeated generic selection should not mask an explicit collocation.
        // Apply this after learned moves but never over a pin, shortcut or manual reading.
        val peer = if (buffer.length in 4..6 && grid.freeReading && grid.available && spelling.shortcuts.isEmpty() &&
            spelling.learnedShortcuts.isEmpty() && !assembly.focusedTail && assembly.carried == null && choices.exactChars.isEmpty() &&
            NineKeySyllableEditor.activeIndex < 0 && recall.lexicon != null && contextScoringOn &&
            !lastCommittedWord.isNullOrBlank() && host.currentLearningSession() != null &&
            rankedPeers.firstOrNull()?.length == 2) {
            NineKeyWholeWord.contextualPeer(buffer, lastCommittedWord, rankedPeers, quality.peers, quality.spellings) { word ->
                quality.allSegmentChips.any { it.word == word } || quality.added.any { it.word == word }
            }
        } else null
        val contextual = if (peer == null) rankedPeers else listOf(peer.first) + (rankedPeers - peer.first)
        return ContextualWords(
            peer, contextual,
        )
    }

    private class FinalPage(
        val operator: MathSymbolSuggestions.Entry?,
        val rejected: Set<String>,
        val publishedChips: List<NineKeySegmentedCandidates.Chip>,
        val orderedPublished: List<String>,
        val peerReading: String?,
    )

    private fun resolveSpans(
        grid: RankedGrid,
        assembly: AssembledPage,
        quality: QualityPass,
        peers: ContextualWords,
    ): FinalPage {
        // A symbol name is a complete reading, never a segment. Leave explicit
        // syllable choices, pinned phrases and continuation runs undisturbed.
        val operator = if (grid.freeReading && grid.available && !assembly.focusedTail && assembly.carried == null &&
            spelling.shortcuts.isEmpty() && NineKeySyllableEditor.activeIndex < 0)
            MathSymbolSuggestions.find(buffer)?.takeUnless { host.isHidden(it.symbol) }
        else null
        val checkSplit = operator != null || (grid.freeReading && grid.available && !preedit.lockedReading &&
            !assembly.focusedTail && assembly.carried == null && grid.unclaimed && buffer.length >= 5 &&
            NineKeySyllableEditor.activeIndex < 0 && quality.allSegmentChips.isNotEmpty() &&
            (strip.wholeLeader != null || peers.contextual.firstOrNull() in words.frequentExact || peers.contextual.firstOrNull() in quality.peers))
        val exactRun = if (!checkSplit) emptySet() else buildSet {
            addAll(words.frequentExact)
            addAll(quality.peers)
            if (operator != null) {
                val matches = ArrayList<String>(24)
                recall.lexicon?.full?.appendExact(buffer, matches, max = 24)
                addAll(matches)
                add(operator.name)
                add(operator.symbol)
            }
            // Only retain abbreviations and learned entries that survived the
            // current reading filter. Unranked fallback rows must be exact.
            if (operator == null) {
                addAll(spelling.common.abbreviated)
                addAll(spelling.learnedShortcuts)
            } else {
                spelling.common.abbreviated.filterTo(this) { it in peers.contextual }
                spelling.learnedShortcuts.filterTo(this) { it in peers.contextual }
            }
        }
        val rejected = if (!checkSplit || operator != null) emptySet() else
            NineKeyPagePublisher.incompatibleFragments(buffer, quality.allSegmentChips, exactRun) { word ->
                recall.lexicon?.full?.readyPinyinOf(word)?.let { NineKeyCandidateRules.encodeDigits(it) }
                    ?: host.readingDigits(word)
            }
        val publishedChips = when {
            operator != null -> emptyList()
            !checkSplit -> quality.allSegmentChips
            else -> quality.allSegmentChips.filterNot { it.word in rejected || it.word in exactRun }
        }
        val withSymbol = when {
            operator != null -> NineKeyPagePublisher.operatorPage(
                operator, peers.contextual, exactRun, operator.name.length >= 3 && grid.unclaimed,
                host.isHidden
            ).also { spelling.shortcutWords.addAll(it) }
            rejected.isEmpty() -> peers.contextual
            else -> peers.contextual.filterNot { it in rejected }.ifEmpty { peers.contextual }
        }
        val slotWords = when {
            operator != null -> withSymbol
            rejected.isEmpty() -> assembly.assembledWords
            else -> assembly.assembledWords.filterNot { it in rejected }
        }
        val slots = if (grid.freeReading && grid.available && !preedit.lockedReading && !assembly.focusedTail && assembly.carried == null &&
            spelling.shortcuts.isEmpty() && NineKeySyllableEditor.activeIndex < 0 && host.currentLearningSession() != null)
            host.selectionSlots(buffer) {
                it in withSymbol || it in slotWords
            } else null
        val orderedPublished = host.filterWords(slots?.order(withSymbol, slotWords) ?: withSymbol).ifEmpty {
            // Final filtering may remove all words after the initial fallback decision.
            if (buffer.isEmpty()) emptyList() else {
                host.literalFallback(buffer, hints.literalText)
            }
        }
        val leader = orderedPublished.firstOrNull()
        val peerReading = if (operator != null && (leader == operator.symbol || leader == operator.name))
            operator.reading else peers.peer?.takeIf { it.first == leader }?.second
        // Resolve against the actual final leader. The compact reading and even the
        // leader can change after selection slots and pinned/hidden entries are applied.
        // shortcutWords also includes automatic mixed readings, not just personal phrases.
        val conflicts = if (operator == null && leader != null && leader.length >= 3 && grid.freeReading &&
            grid.available && pickedInitials == null && pickedReading == null && !assembly.focusedTail &&
            assembly.carried == null && spelling.shortcuts.isEmpty() && NineKeySyllableEditor.activeIndex < 0) {
            val hint = peerReading ?: recall.commonIndex.previewSpelling(leader, buffer) ?: preedit.preview
            NineKeyPagePublisher.conflictingTails(buffer, hint, orderedPublished, spelling.learnedShortcuts.toSet()) {
                recall.lexicon?.full?.readyPinyinOf(it)?.let(NineKeyCandidateRules::encodeDigits)
            }
        } else emptySet()
        if (conflicts.isNotEmpty()) return FinalPage(
            operator, rejected + conflicts, publishedChips.filterNot { it.word in conflicts },
            orderedPublished.filterNot { it in conflicts }, peerReading,
        )
        return FinalPage(
            operator, rejected, publishedChips, orderedPublished, peerReading,
        )
    }
}
