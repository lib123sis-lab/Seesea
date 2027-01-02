/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.QuestionReadings
import org.fcitx.fcitx5.android.data.correction.NeighborCorrection
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.input.candidates.ReadingContext
import org.fcitx.fcitx5.android.data.pinyin.MathSymbolSuggestions
import org.fcitx.fcitx5.android.input.candidates.CommonPhrases
import org.fcitx.fcitx5.android.data.ranking.JiebaPos
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.utils.EditorIdentity
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.bar.PreeditRemainderTracker
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker

/** Owns speculative spelling and its tap tickets until the matching engine page arrives. */
internal class StripPreview(
    private val host: Host,
    private val queries: StripCandidateQueries,
    private val paging: StripPagingController,
    private val selection: CandidateSelectionController,
    private val preeditRemainder: PreeditRemainderTracker,
    private val queryFrame: StripQueryFrame,
) {
    interface Host : StripCandidateQueries.Host {
        val view: RecyclerView
        val adapter: HorizontalCandidateViewAdapter
        val doublePinyin: Boolean
        val pinned: Boolean
        val lastCommittedSegment: String
        fun passwordFieldNow(): Boolean
        fun scheduleStrip(ready: Boolean)
        fun publishExpandState(total: Int, count: Int)
    }
    private val service get() = host.service
    private val view get() = host.view
    private val preeditComponent get() = host.preeditComponent
    private val adapter get() = host.adapter

    // Do not leave a selectable old page under a newer keyboard preview.
    // A short grace period avoids a loading flash on ordinary single taps.
    private var previewCheckPosted = false
    private var previewDelayed = false
    private val checkPendingPage = Runnable {
        previewCheckPosted = false
        previewDelayed = preeditComponent.awaitingSuffix(host.panelPreedit)
        if (previewDelayed) host.requestRender()
    }

    // Start only after key dispatch. The worker is still debounced and cannot publish
    // until its editor, epoch, spelling and live context have been checked.
    private var previewQueryPosted = false
    private val previewQuery = Runnable {
        previewQueryPosted = false
        val pending = preeditComponent.pendingSpelling
        if (pendingWordPage?.code != pending && preeditComponent.awaitingSuffix(host.panelPreedit))
            prefetchCorrection(pending)
    }

    private fun prefetchCorrection(pending: String) {
        if (pending.length in 8..40 && !host.doublePinyin && !host.englishMode && !host.t9EnglishActive() &&
            !host.preeditHadCommittedPart && !paging.deepActive && !host.passwordFieldNow() &&
            service.currentInputEditorInfo != null && service.isInputViewShown &&
            NineKeyLocalCandidates.preedit() == null && !NineKeyLocalCandidates.hasLocalChips() &&
            host.lastCommittedSegment.isEmpty()) {
            queries.corrections(pending, eligible = true, preview = true)
        }
    }

    private fun checkPreviewPage() {
        // Stop speculative lookups sharing the serial engine before the next
        // panel arrives. Leave the visible page and the actual key queue intact.
        if (host.panelPreedit.isNotEmpty() && !host.englishMode && !host.doublePinyin &&
            !host.preeditHadCommittedPart && preeditComponent.awaitingSuffix(host.panelPreedit) &&
            NineKeyLocalCandidates.preedit() == null && !paging.deepActive &&
            queryFrame.previewAhead()) {
            queries.clearCandidateRefinements()
        }
        if (!previewQueryPosted && preeditComponent.awaitingTypedKeys &&
            preeditComponent.pendingSpelling.length in 8..40 && !host.doublePinyin && !host.englishMode &&
            view.isAttachedToWindow) previewQueryPosted = view.post(previewQuery)
        if (!preeditComponent.awaitingTypedKeys) {
            clearPreviewCheck()
        } else if (previewDelayed) {
            host.requestRender()
        } else if (!previewCheckPosted) {
            // Keep a single deadline across a burst, even when key intervals are below 100 ms.
            previewCheckPosted = view.postDelayed(checkPendingPage, 100L)
        }
    }

    fun clearPreviewCheck() {
        if (previewQueryPosted) view.removeCallbacks(previewQuery)
        previewQueryPosted = false
        if (previewCheckPosted) view.removeCallbacks(checkPendingPage)
        previewCheckPosted = false
        previewDelayed = false
    }

    fun onTypingKey(typed: String?, backspace: Boolean, erasedUnsent: Boolean) {
        prefix = null
        previewHits = emptyList()
        val eligible = (backspace || typed?.singleOrNull()?.let { it in 'a'..'z' } == true) &&
            !host.englishMode && !host.t9EnglishActive() && !host.preeditHadCommittedPart &&
            !host.passwordFieldNow() && service.isInputViewShown && service.currentInputConnection != null &&
            service.currentInputEditorInfo != null
        if (backspace && eligible) {
            // A deletion in a repeated run (aaa → aa) also looks like a
            // suffix-only engine response. It consumes no candidate prefix.
            if (host.lastCommittedSegment.isEmpty()) preeditRemainder.reset() else preeditRemainder.onTypingKey(null)
            preeditComponent.previewBackspace(erasedUnsent, host::requestRender)
            checkPreviewPage()
            return
        }
        val key = if (eligible) typed?.singleOrNull()?.takeIf { it in 'a'..'z' } else null
        preeditRemainder.onTypingKey(key)
        preeditComponent.previewTypedKey(key, host::requestRender)
        if (preeditComponent.awaitingTypedKeys) {
            val pending = preeditComponent.pendingSpelling
            queries.onSpellingAdvanced(pending)
            previewCode = pending
            previewHits = if (pending.length >= 4 && !host.doublePinyin && !host.englishMode)
                readyWords(pending)
            else emptyList()
            val local = previewHits.isNotEmpty() ||
                (pending.length == 3 && CommonReadings.current.negativeComplement(pending) != null) ||
                ExactPhrasePromotion.neighborParticle(pending) != null
            val prompt = local || (!host.doublePinyin && pending.length in 4..14 &&
                (adapter.itemCount == 0 || adapter.nativeIndices.firstOrNull() == NineKeyLocalCandidates.PLACEHOLDER_INDEX))
            // The spelling label changes synchronously. Do not leave the preceding
            // syllable's selectable row under a new multi-syllable spelling for 100 ms.
            if (host.panelPreedit.isEmpty() || showing || prompt || needsFreshRow(pending))
                host.scheduleStrip(prompt)
        }
        checkPreviewPage()
    }

    private fun needsFreshRow(code: String) = code.length >= 4 && !host.doublePinyin &&
        adapter.itemCount > 0 && preeditComponent.awaitingSuffix(host.panelPreedit)

    // Only reuse positive dictionary hits for the next render of the same keystroke.
    // User choices, hidden words and context are checked again even for cached matches.
    private var previewCode = ""
    private var previewHits = emptyList<String>()
    private var pendingWordPage: PendingWordPage? = null
    private var owner: EditorIdentity? = null
    val showing get() = owner != null

    private fun validPendingEditor() = owner?.matches(service.inputSessionId, service.directEditGeneration, service.currentInputConnection) == true

    fun clearPage() {
        previewCode = ""
        previewHits = emptyList()
        pendingWordPage = null
        owner = null
    }

    fun forgetPendingWord() {
        clearPage()
        prefix = null
    }

    // Use only ready, bounded lookups here. A completed utterance can reach space
    // before the engine acknowledges the last syllable. Keep both the literal and
    // corrected readings on the same pending page, with editor-bound tickets.
    private fun pendingQuestion(code: String): List<String> {
        if (code.length !in 7..26 || !code.endsWith("ma") || code.first() !in "zncs") return emptyList()
        val full = NineKeyLexicon.current()?.full ?: return emptyList()
        val known = full.readyWordLookup() ?: return emptyList()
        if (CommonReadings.current.exactWords(code).isNotEmpty() ||
            PinyinAbbrevIndex.exactPhrase(code) != null || full.spelledWords(code, 1).isNotEmpty()) return emptyList()
        val choice = QuestionReadings.analyze(code, CorrectionPolicy.read(host.context).near,
            { full.spelledWords(it, 32) }, known, JiebaPos.current::posOf, NeighborCorrection::adjacent)
            ?: return emptyList()
        return listOfNotNull(choice.word, choice.alternative?.takeUnless(HiddenCandidates::isHidden))
    }

    // Only inspect the installed index on key dispatch. Larger dictionary and
    // correction probes run after dispatch and the matching engine frame can cancel them.
    private fun readyWords(code: String) = CommonReadings.current.previewInitials(code).ifEmpty {
        PinyinAbbrevIndex.provisionalPhrases(code)
    }

    private fun earlyWords(code: String, epoch: Long = service.keyDispatchEpoch): List<String> {
        if (!service.fullPinyinActive || host.doublePinyin || host.englishMode || service.searchKeys.awaitingRestart ||
            host.preeditHadCommittedPart || host.lastCommittedSegment.isNotEmpty() ||
            host.t9EnglishActive() || !NineKeyLocalCandidates.code().isNullOrEmpty() ||
            host.pinned || host.passwordFieldNow() || !service.isInputViewShown ||
            service.currentInputConnection == null || paging.deepActive ||
            SingleSyllableChars.preferLiteralReading(code)) return emptyList()
        val particle = ExactPhrasePromotion.neighborParticle(code)
        val complement = CommonReadings.current.negativeComplement(code)?.takeIf {
            ReadingContext.fitsComplement(it, queries.contextPreviousText)
        }
        val choices = if (complement != null) listOf(complement)
        else if (code == "nani") CommonPhrases.lookup(code)
        else if (particle != null && CorrectionPolicy.read(host.context).near &&
            CommonReadings.current.exactWords(code).isEmpty() && PinyinAbbrevIndex.exactPhrase(code) == null &&
            ReadingContext.allowEarlyParticle(code, queries.contextPreviousText)) listOf(particle)
        else if (code.length == 1) InitialCandidateStrip.preview(code[0])
        else if (code == previewCode && previewHits.isNotEmpty()) previewHits
        else CommonReadings.current.previewInitials(code).ifEmpty { PinyinAbbrevIndex.provisionalPhrases(
            code, { NineKeyLexicon.current()?.full?.spelledWords(it, 13).orEmpty() },
            { JiebaPos.current.frequency(it) }
        ) }.ifEmpty {
            val common = CommonReadings.current
            val literal = common.previewCompressed(code)?.takeIf {
                PinyinAbbrevIndex.exactPhrase(code) == null &&
                    NineKeyLexicon.current()?.full?.spelledWords(code, 1)?.isEmpty() == true
            } ?: if (code.length in 10..24 && code.endsWith("ma"))
                common.provisionalQuestion(code, NineKeyLexicon.current()?.full, HiddenCandidates::isHidden)
            else common.provisionalQuantity(code, NineKeyLexicon.current()?.full)
            if (literal != null) listOf(literal)
            else pendingQuestion(code).ifEmpty {
                val initial = if (code.length in 6..14 && code[0] !in "aeo" && code[1] !in "aeiouv" &&
                    PinyinAbbrevIndex.exactPhrase(code) == null &&
                    NineKeyLexicon.current()?.full?.spelledWords(code, 1)?.isEmpty() == true)
                    common.previewInitialEdit(code, CorrectionPolicy.read(host.context)) else null
                listOfNotNull(initial ?: queries.previewGap(code, epoch))
            }
        }
        if (choices.isEmpty()) return emptyList()
        val slots = UserCandidateRanker.get(host.context).selectionSlots(code)
        val words = if (choices.size == 2)
            ReadingContext.orderedPair(code, choices, queries.contextPreviousText, slots?.first) else choices
        val head = words.first()
        // Never replace a personal choice or demote a hidden leader into an automatic fallback.
        if (slots?.first?.let { it != head && !HiddenCandidates.isHidden(it) } == true ||
            slots?.visible?.let { it !in words && !HiddenCandidates.isHidden(it) } == true) return emptyList()
        val custom = UserShortcutIndex.current.first(code)
        if (custom != null && custom != head && !HiddenCandidates.isHidden(custom)) return emptyList()
        if (words.any(HiddenCandidates::isHidden) || PinnedCandidates.words(host.context, code).isNotEmpty() ||
            MathSymbolSuggestions.find(code) != null) return emptyList()
        return words
    }

    fun handlePinyinSpace(beforeSpace: Long): PinyinSpace {
        if (!service.fullPinyinActive || host.doublePinyin || host.englishMode || NineKeyLocalCandidates.preedit() != null)
            return PinyinSpace.STRIP
        val ahead = preeditComponent.awaitingSuffix(host.panelPreedit)
        val code = preeditComponent.pendingSelectionCode()
        // Space can precede the scheduled frame. Publish through the same
        // editor-bound path as a tap, and never use the old prefix index.
        if (ahead && code.length >= 4 && code == preeditComponent.pendingSpelling &&
            pendingWordPage?.code != code && !NineKeyLocalCandidates.hasLocalChips() &&
            !selection.rewritingSegment()) {
            val head = earlyWords(code, beforeSpace).firstOrNull()
            if (head != null && service.keyDispatchEpoch == beforeSpace + 1) {
                commit(head, PENDING_WORD_INDEX, code)
                return PinyinSpace.PENDING_WORD
            }
        }
        val page = pendingWordPage
        val target = PinyinSpace.target(page, beforeSpace, code, ahead)
        if (target == PinyinSpace.PENDING_WORD && page != null) {
            // Retry only a rejected preflight. After an editor write its result
            // may be uncertain, so never send a second space.
            if (!validPendingEditor()) return PinyinSpace.PENDING_WORD
            if (!matches(page, PENDING_WORD_INDEX, page.words.first(), code, beforeSpace)) {
                forgetPendingWord()
                host.requestRender()
                return PinyinSpace.ENGINE
            }
            commit(page.words.first(), PENDING_WORD_INDEX, code)
        }
        return target
    }

    private fun selectPendingWord(
        page: PendingWordPage, index: Int, word: String, epoch: Long = service.keyDispatchEpoch,
    ): Boolean {
        if (page !== pendingWordPage) return false
        val code = preeditComponent.pendingSelectionCode()
        if (!validPendingEditor() || !matches(page, index, word, code, epoch)) {
            forgetPendingWord()
            host.requestRender()
            return false
        }
        return commit(word, index, code)
    }

    private fun matches(page: PendingWordPage, index: Int, word: String, code: String, epoch: Long) =
        page.current(epoch) && code == page.code &&
            page.accepts(index, word, code, earlyWords(code, epoch), adapter.candidates, adapter.nativeIndices)

    private fun commit(word: String, index: Int, code: String): Boolean {
        forgetPendingWord()
        return selection.commitPendingWord(index, word, code).also { if (!it) host.requestRender() }
    }

    fun pendingWordTap(index: Int, word: String): () -> Unit {
        val page = pendingWordPage
        return {
            if (page != null) selectPendingWord(page, index, word)
        }
    }

    private fun confirmedStem(stem: String): String? {
        val word = CommonReadings.current.exactWords(stem).firstOrNull()
            ?: NineKeyLexicon.current()?.full?.spelledWords(stem, 1)?.firstOrNull()
        return word?.takeIf { it.length >= 2 && !HiddenCandidates.isHidden(it) }
    }

    private var prefix: WaitingPrefix? = null

    fun prefixTap(word: String): () -> Unit {
        val shown = prefix
        return { if (shown != null && shown === prefix && shown.word == word) shown.tapped = true }
    }

    // A prefix can never consume the remaining letters. A tap is fulfilled
    // only through the matching engine row, with its own current native index.
    fun resolvePrefix(visible: Array<String>, ids: IntArray) {
        val shown = prefix ?: return
        if (host.panelPreedit != shown.code) return
        prefix = null
        if (host.englishMode || host.doublePinyin || host.preeditHadCommittedPart || host.passwordFieldNow() ||
            !service.fullPinyinActive || !service.isInputViewShown || service.searchKeys.awaitingRestart ||
            NineKeyLocalCandidates.preedit() != null || paging.deepActive || HiddenCandidates.isHidden(shown.word)) return
        val index = shown.nativeIndex(service.keyDispatchEpoch, service.inputSessionId,
            service.directEditGeneration, service.currentInputConnection, visible, ids) ?: return
        selection.selectionAction(index, shown.word).invoke()
    }

    // A verified prefix also needs the strip before the first native frame.
    // It remains a placeholder, never a whole-word commit ticket.
    fun hasPendingWord() = validPendingEditor() && when (adapter.nativeIndices.firstOrNull()) {
        PENDING_WORD_INDEX -> pendingWordPage?.code == preeditComponent.pendingSpelling
        NineKeyLocalCandidates.PLACEHOLDER_INDEX -> prefix?.code == preeditComponent.pendingSpelling
        else -> false
    }

    fun renderPendingSpelling() {
        // A delayed prefix is never selectable. Only the complete local reading
        // may get a keyboard-owned ticket while the native page catches up.
        val pending = preeditComponent.pendingSpelling
        if (pending.isEmpty() && preeditComponent.awaitingTypedKeys &&
            NineKeyLocalCandidates.preedit() == null && !paging.deepActive) {
            forgetPendingWord()
            if (adapter.itemCount != 0) {
                adapter.updateCandidates(emptyArray(), 0)
                host.publishExpandState(0, 0)
            }
            return
        }
        val current = adapter.nativeIndices.firstOrNull()
        val showingPending = current == NineKeyLocalCandidates.PLACEHOLDER_INDEX || current == PENDING_WORD_INDEX
        if (pending.isNotEmpty() && NineKeyLocalCandidates.preedit() == null && !paging.deepActive) {
            val words = earlyWords(pending)
            if (words.isEmpty()) {
                if (pending.length < 6 && !needsFreshRow(pending) && adapter.itemCount != 0 && !previewDelayed && !showingPending) return
                val hint = WaitingPrefix.stem(pending)?.let { stem ->
                    if (!host.doublePinyin && !host.englishMode && !host.passwordFieldNow() &&
                        PinyinAbbrevIndex.exactPhrase(pending) == null &&
                        UserShortcutIndex.current.first(pending) == null &&
                        PinnedCandidates.words(host.context, pending).isEmpty())
                        earlyWords(stem).firstOrNull { it.length >= 2 } ?: confirmedStem(stem) else null
                }
                val label = hint ?: pending
                if (current == NineKeyLocalCandidates.PLACEHOLDER_INDEX && adapter.candidates.singleOrNull() == label &&
                    (hint == null || prefix?.code == pending)) return
                // Search in the existing debounced worker while the engine still owns
                // only the prefix. Weak or conflicting suggestions must wait for the full page.
                prefetchCorrection(pending)
                forgetPendingWord()
                if (hint != null) {
                    val editor = EditorIdentity(service.inputSessionId, service.directEditGeneration, service.currentInputConnection)
                    owner = editor
                    prefix = WaitingPrefix(pending, hint, service.keyDispatchEpoch, editor)
                }
                adapter.updateCandidates(arrayOf(label), 0, intArrayOf(NineKeyLocalCandidates.PLACEHOLDER_INDEX),
                    rebindWidths = hint != null)
            } else {
                val prior = pendingWordPage
                if (prior != null && prior.current(service.keyDispatchEpoch) &&
                    validPendingEditor() && prior.accepts(PENDING_WORD_INDEX, words.first(),
                        pending, words, adapter.candidates, adapter.nativeIndices)) return
                val page = PendingWordPage(pending, words, service.keyDispatchEpoch)
                pendingWordPage = page
                owner = EditorIdentity(service.inputSessionId, service.directEditGeneration, service.currentInputConnection)
                // A different spelling can produce identical labels. Rebind their captured page.
                adapter.updateCandidates(words.toTypedArray(), 0, page.indices,
                    rebindWidths = current == PENDING_WORD_INDEX)
            }
            host.publishExpandState(0, 0)
        }
    }
}
