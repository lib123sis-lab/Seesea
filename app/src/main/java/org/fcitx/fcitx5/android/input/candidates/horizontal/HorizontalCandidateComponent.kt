/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.PinyinSpill

import org.fcitx.fcitx5.android.data.theme.ThemeManager

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.ports.CandidatePort
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.candidates.expanded.window.BaseExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.candidates.EmailChipPaging
import org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.View
import android.widget.PopupWindow
import android.view.MotionEvent
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.contacts.ContactsSuggestion
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.fcitx.fcitx5.android.data.emoji.RecentEmoji
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.fcitx.fcitx5.android.input.candidates.CandidatePageState
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.CandidateChipTypes
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.bar.CandidateStripPolicy
import org.fcitx.fcitx5.android.input.bar.PreeditRemainder
import org.fcitx.fcitx5.android.input.bar.PreeditRemainderTracker
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesUpdated
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.input.bar.ControlGestures
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CommonPhrases
import org.fcitx.fcitx5.android.input.candidates.HotwordCandidates
import org.fcitx.fcitx5.android.input.candidates.CandidateChipText
import org.fcitx.fcitx5.android.input.candidates.EmojiSlot
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion
import org.fcitx.fcitx5.android.input.candidates.EnglishHabit
import org.fcitx.fcitx5.android.input.candidates.KaomojiSuggestions
import org.fcitx.fcitx5.android.input.candidates.LatinCandidates
import org.fcitx.fcitx5.android.input.candidates.RemainderCandidateFilter
import org.fcitx.fcitx5.android.input.candidates.CandidateMerge
import org.fcitx.fcitx5.android.input.candidates.CandidateNormalizer
import org.fcitx.fcitx5.android.input.candidates.CandidateSession
import org.fcitx.fcitx5.android.input.candidates.CandidateSnapshot
import org.fcitx.fcitx5.android.input.candidates.CandidateSourceStats
import org.fcitx.fcitx5.android.input.candidates.CandidateStripCapacity
import org.fcitx.fcitx5.android.input.candidates.CandidateSyllableText
import org.fcitx.fcitx5.android.input.candidates.CandidateVariantCollapse
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions
import org.fcitx.fcitx5.android.input.candidates.MergedCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedDedup
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.FlexboxVerticalDecoration
import org.fcitx.fcitx5.android.data.prefs.HorizontalCandidateMode.AlwaysFillWidth
import org.fcitx.fcitx5.android.data.prefs.HorizontalCandidateMode.AutoFillWidth
import org.fcitx.fcitx5.android.data.prefs.HorizontalCandidateMode.NeverFillWidth
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.preedit.CommittedCandidateFilter
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.input.candidates.ReadingContext
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.utils.MainThreadBudget
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import kotlin.math.max
import timber.log.Timber

/** 二.1：送给 ContextScorer 的前文窗口，与 `ContextScorer.MAX_CONTEXT_CHARS` 同量级。 */
internal const val CONTEXT_WINDOW_CHARS = 32

/** G50：从上屏文本里回退找「上一个词」时最多看几个字，与 `ContextScorer.MAX_CONTEXT_CHARS` 对齐。 */
internal const val CORRECTION_CONTEXT_CHARS = 8

/** 二.9：分段候选的分隔组从 1000 起，避开 [CandidateGroups] 已有的 0..4。 */
internal const val SEGMENT_GROUP_BASE = 1000
internal const val MAX_EMAIL_CHIPS_PER_PAGE = 3

internal const val PREF_SENTENCE_DECODE = "sentence_decode"

/** 三.3B: how many unified-source aux hits the 26-key strip asks for per preedit. */
internal const val UNIFIED_AUX_LIMIT = 24

class HorizontalCandidateComponent :
    UniqueViewComponent<HorizontalCandidateComponent, RecyclerView>(), InputBroadcastReceiver, CandidatePort {

    private val service by manager.inputMethodService()
    private val context by manager.context()
    private val fcitx by manager.fcitx()
    private val theme by manager.theme()
    private val bar: KawaiiBarComponent by manager.must()
    private val preeditComponent: PreeditComponent by manager.must()

    private val queries: StripCandidateQueries = StripCandidateQueries(object : StripCandidateQueries.Host {
        override val context: Context get() = this@HorizontalCandidateComponent.context
        override val service: FcitxInputMethodService get() = this@HorizontalCandidateComponent.service
        override val preeditComponent: PreeditComponent get() = this@HorizontalCandidateComponent.preeditComponent
        override val enhancementPrefs: android.content.SharedPreferences get() = this@HorizontalCandidateComponent.enhancementPrefs
        override val contactsProvider: () -> List<Pair<String, String>> get() = this@HorizontalCandidateComponent.contactsProvider
        override val engineTotal: Int get() = this@HorizontalCandidateComponent.engineTotal
        override val engineBaseTexts: Array<String> get() = this@HorizontalCandidateComponent.engineBaseTexts
        override val panelPreedit: String get() = this@HorizontalCandidateComponent.panelPreedit
        override val englishMode: Boolean get() = this@HorizontalCandidateComponent.englishMode
        override val preeditHadCommittedPart: Boolean get() = this@HorizontalCandidateComponent.preeditHadCommittedPart
        override fun requestRender() = this@HorizontalCandidateComponent.requestRender()
        override fun pendingWordReady() = scheduleStrip(true)
        override fun t9EnglishActive(): Boolean = this@HorizontalCandidateComponent.t9EnglishActive()
    })

    private val ranking: StripCandidateRanking = StripCandidateRanking(object : StripCandidateRanking.Host {
        override val context: Context get() = this@HorizontalCandidateComponent.context
        override val englishMode: Boolean get() = this@HorizontalCandidateComponent.englishMode
        override val panelPreedit: String get() = this@HorizontalCandidateComponent.panelPreedit
        override val preeditHadCommittedPart: Boolean get() = this@HorizontalCandidateComponent.preeditHadCommittedPart
        override val lastCode: String get() = this@HorizontalCandidateComponent.lastCode
        override val lastCommittedCode: String get() = this@HorizontalCandidateComponent.lastCommittedCode
        override val lastCommittedSegment: String get() = this@HorizontalCandidateComponent.lastCommittedSegment
        override val latinRawPreedit: String get() = this@HorizontalCandidateComponent.latinRawPreedit
        override val recentEmoji: List<String> get() = this@HorizontalCandidateComponent.recentEmoji
        override val arithmeticCommittedIndex: Int get() = this@HorizontalCandidateComponent.arithmeticCommittedIndex
        override val contextualUnitIndex: Int get() = this@HorizontalCandidateComponent.contextualUnitIndex
        override val auxIndexBase: Int get() = this@HorizontalCandidateComponent.auxIndexBase
        override val emojiAuxIndex: Int get() = this@HorizontalCandidateComponent.emojiAuxIndex
        override val emojiRecommendIndex: Int get() = this@HorizontalCandidateComponent.emojiRecommendIndex
        override val appliedHostComposition: String? get() = service.appliedHostComposition()
        override fun latinPanelVisible(): Boolean = this@HorizontalCandidateComponent.latinPanelVisible()
        override fun t9EnglishActive(): Boolean = this@HorizontalCandidateComponent.t9EnglishActive()
        override fun passwordFieldNow(): Boolean = this@HorizontalCandidateComponent.passwordFieldNow()
    }, queries)

    private var emojiExpiry: Runnable? = null
    private fun clearEmojiExpiry() {
        emojiExpiry?.let { view.removeCallbacks(it) }
        emojiExpiry = null
    }

    // Do not leave a selectable old page under a newer keyboard preview.
    // A short grace period avoids a loading flash on ordinary single taps.
    private var previewCheckPosted = false
    private var previewDelayed = false
    private val checkPendingPage = Runnable {
        previewCheckPosted = false
        previewDelayed = preeditComponent.awaitingSuffix(panelPreedit)
        if (previewDelayed) requestRender()
    }

    // Start only after key dispatch. The worker is still debounced and cannot publish
    // until its editor, epoch, spelling and live context have been checked.
    private var previewQueryPosted = false
    private val previewQuery = Runnable {
        previewQueryPosted = false
        if (preeditComponent.awaitingSuffix(panelPreedit)) prefetchCorrection(preeditComponent.pendingSpelling)
    }

    private fun prefetchCorrection(pending: String) {
        if (pending.length in 8..40 && !doublePinyin && !englishMode && !t9EnglishActive() &&
            !preeditHadCommittedPart && !paging.deepActive && !passwordFieldNow() &&
            service.currentInputEditorInfo != null && service.isInputViewShown &&
            NineKeyLocalCandidates.preedit() == null && !NineKeyLocalCandidates.hasLocalChips() &&
            lastCommittedSegment.isEmpty()) {
            queries.corrections(pending, eligible = true, preview = true)
        }
    }

    private fun checkPreviewPage() {
        // Stop speculative lookups sharing the serial engine before the next
        // panel arrives. Leave the visible page and the actual key queue intact.
        if (panelPreedit.isNotEmpty() && !englishMode && !doublePinyin &&
            !preeditHadCommittedPart && preeditComponent.awaitingSuffix(panelPreedit) &&
            NineKeyLocalCandidates.preedit() == null && !paging.deepActive &&
            queryFrame.previewAhead()) {
            queries.clearCandidateRefinements()
        }
        if (!previewQueryPosted && preeditComponent.awaitingTypedKeys &&
            preeditComponent.pendingSpelling.length in 8..40 && !doublePinyin && !englishMode &&
            view.isAttachedToWindow) previewQueryPosted = view.post(previewQuery)
        if (!preeditComponent.awaitingTypedKeys) {
            clearPreviewCheck()
        } else if (previewDelayed) {
            requestRender()
        } else if (!previewCheckPosted) {
            // Keep a single deadline across a burst, even when key intervals are below 100 ms.
            previewCheckPosted = view.postDelayed(checkPendingPage, 100L)
        }
    }

    private fun clearPreviewCheck() {
        if (previewQueryPosted) view.removeCallbacks(previewQuery)
        previewQueryPosted = false
        if (previewCheckPosted) view.removeCallbacks(checkPendingPage)
        previewCheckPosted = false
        previewDelayed = false
    }

    internal fun onTypingKey(typed: String?, backspace: Boolean = false) {
        if (backspace && !englishMode && !t9EnglishActive() && !preeditHadCommittedPart &&
            !passwordFieldNow() && service.isInputViewShown && service.currentInputConnection != null &&
            service.currentInputEditorInfo != null) {
            // A deletion in a repeated run (aaa → aa) also looks like a
            // suffix-only engine response. It consumes no candidate prefix.
            if (lastCommittedSegment.isEmpty()) preeditRemainder.reset() else preeditRemainder.onTypingKey(null)
            preeditComponent.previewBackspace(::requestRender)
            checkPreviewPage()
            return
        }
        val key = typed?.singleOrNull()?.takeIf {
            it in 'a'..'z' && !englishMode && !t9EnglishActive() &&
                !preeditHadCommittedPart &&
                !passwordFieldNow() && service.isInputViewShown &&
                service.currentInputConnection != null && service.currentInputEditorInfo != null
        }
        preeditRemainder.onTypingKey(key)
        preeditComponent.previewTypedKey(key, ::requestRender)
        if (preeditComponent.awaitingTypedKeys) {
            val pending = preeditComponent.pendingSpelling
            val local = pending.length >= 4 && !doublePinyin && !englishMode &&
                org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex.provisionalPhrases(pending).isNotEmpty()
            if (panelPreedit.isEmpty() || pendingWordEditor != null || local) scheduleStrip(local)
        }
        checkPreviewPage()
    }

    internal fun onHostCommit() {
        forgetPendingWord()
        clearPreviewCheck()
        preeditComponent.clearPendingKeys()
        if (adapter.nativeIndices.firstOrNull() == PENDING_WORD_INDEX) {
            adapter.updateCandidates(emptyArray(), 0)
            publishExpandState(0, 0)
            bar.refreshCandidateStrip()
        }
        org.fcitx.fcitx5.android.input.candidates.KeyTouchEvidence.clear()
    }

    private val paging: StripPagingController = StripPagingController(object : StripPagingController.Host {
        override val service: FcitxInputMethodService get() = this@HorizontalCandidateComponent.service
        override val engineBaseTexts: Array<String> get() = this@HorizontalCandidateComponent.engineBaseTexts
        override val engineTotal: Int get() = this@HorizontalCandidateComponent.engineTotal
        override val panelPreedit: String get() = this@HorizontalCandidateComponent.panelPreedit
        override val candidateRevision: Long get() = this@HorizontalCandidateComponent.candidateRevision
        override val view: RecyclerView get() = this@HorizontalCandidateComponent.view
        override val fcitx: org.fcitx.fcitx5.android.daemon.FcitxConnection get() = this@HorizontalCandidateComponent.fcitx
        override fun requestRender() = this@HorizontalCandidateComponent.requestRender()
        override fun dismissCandidateActions() = this@HorizontalCandidateComponent.dismissCandidateActions()
    })

    private val selection: CandidateSelectionController = CandidateSelectionController(object : CandidateSelectionController.Host {
        override fun candidateText(index: Int, raw: String) =
            this@HorizontalCandidateComponent.candidateText(index, raw)
        override val previewAhead get() = preeditComponent.awaitingSuffix(panelPreedit)
        override val context: Context get() = this@HorizontalCandidateComponent.context
        override val view: RecyclerView get() = this@HorizontalCandidateComponent.view
        override val adapter: HorizontalCandidateViewAdapter get() = this@HorizontalCandidateComponent.adapter
        override val service: FcitxInputMethodService get() = this@HorizontalCandidateComponent.service
        override val windowManager: InputWindowManager get() = this@HorizontalCandidateComponent.windowManager
        override val candidateRevision: Long get() = this@HorizontalCandidateComponent.candidateRevision
        override val candidateSession: CandidateSession get() = this@HorizontalCandidateComponent.candidateSession
        override val engineTexts: Array<String> get() = this@HorizontalCandidateComponent.engineTexts
        override val lastSnapshotTexts: Array<String> get() = this@HorizontalCandidateComponent.lastSnapshotTexts
        override val lastSnapshotIndices: IntArray get() = this@HorizontalCandidateComponent.lastSnapshotIndices
        override val lastCode: String get() = this@HorizontalCandidateComponent.lastCode
        override val englishMode: Boolean get() = this@HorizontalCandidateComponent.englishMode
        override val panelPreedit: String get() = this@HorizontalCandidateComponent.panelPreedit
        override val latinRawPreedit: String get() = this@HorizontalCandidateComponent.latinRawPreedit
        override val preeditHadCommittedPart: Boolean get() = this@HorizontalCandidateComponent.preeditHadCommittedPart
        override val contextualUnitOffer: FcitxInputMethodService.ContextualUnitOffer? get() = this@HorizontalCandidateComponent.contextualUnitOffer
        override val arithmeticCommittedIndex: Int get() = this@HorizontalCandidateComponent.arithmeticCommittedIndex
        override val contextualUnitIndex: Int get() = this@HorizontalCandidateComponent.contextualUnitIndex
        override val auxIndexBase: Int get() = this@HorizontalCandidateComponent.auxIndexBase
        override val emojiAuxIndex: Int get() = this@HorizontalCandidateComponent.emojiAuxIndex
        override val emojiRecommendIndex: Int get() = this@HorizontalCandidateComponent.emojiRecommendIndex
        override fun t9EnglishActive(): Boolean = this@HorizontalCandidateComponent.t9EnglishActive()
        override fun latinPanelVisible(): Boolean = this@HorizontalCandidateComponent.latinPanelVisible()
        override fun openEmojiPicker() = this@HorizontalCandidateComponent.openEmojiPicker()
        override fun refreshExpanded(count: Int) = this@HorizontalCandidateComponent.refreshExpanded(count)
        override fun requestRender() = this@HorizontalCandidateComponent.requestRender()
        override fun saveCommittedSegment(word: String) {
            if (word.any { it in '㐀'..'鿿' }) {
                lastCommittedSegment = word
                lastCommittedCode = preeditRemainder.committedCode
            }
        }
        override fun saveRecentEmoji(items: List<String>) { recentEmoji = items }
        override fun clearOffer() { this@HorizontalCandidateComponent.contextualUnitOffer = null }
    }, queries, ::clearEmojiExpiry, paging)

    private var pendingWordPage: PendingWordPage? = null
    private var pendingWordSession = -1L
    private var pendingWordMovement = -1L
    private var pendingWordEditor: android.view.inputmethod.InputConnection? = null

    private fun validPendingEditor() = pendingWordEditor != null &&
        pendingWordEditor === service.currentInputConnection && pendingWordSession == service.inputSessionId &&
        pendingWordMovement == service.directEditGeneration

    private fun forgetPendingWord() {
        pendingWordPage = null
        pendingWordEditor = null
        pendingWordSession = -1L
        pendingWordMovement = -1L
    }

    private fun earlyWords(code: String, epoch: Long = service.keyDispatchEpoch): List<String> {
        if (!service.fullPinyinActive || doublePinyin || englishMode || service.searchKeys.awaitingRestart ||
            preeditHadCommittedPart || lastCommittedSegment.isNotEmpty() ||
            t9EnglishActive() || !NineKeyLocalCandidates.code().isNullOrEmpty() ||
            pinnedCandidates.isNotEmpty() || passwordFieldNow() || !service.isInputViewShown ||
            service.currentInputConnection == null || paging.deepActive ||
            SingleSyllableChars.preferLiteralReading(code)) return emptyList()
        val words = org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex.provisionalPhrases(
            code, { NineKeyLexicon.current()?.full?.spelledWords(it, 13).orEmpty() },
            { org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.frequency(it) }
        ).ifEmpty {
            val literal = if (code.length in 10..24 && code.endsWith("ma"))
                org.fcitx.fcitx5.android.input.candidates.CommonReadings.current.provisionalQuestion(
                    code, NineKeyLexicon.current()?.full, HiddenCandidates::isHidden
                ) else null
            listOfNotNull(literal ?: queries.previewGap(code, epoch))
        }
        val head = words.firstOrNull() ?: return emptyList()
        // Never replace a personal choice or demote a hidden leader into an automatic fallback.
        val slots = UserCandidateRanker.get(context).selectionSlots(code)
        if (slots?.first?.let { it != head && !HiddenCandidates.isHidden(it) } == true ||
            slots?.visible?.let { it !in words && !HiddenCandidates.isHidden(it) } == true) return emptyList()
        val custom = org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.current.first(code)
        if (custom != null && custom != head && !HiddenCandidates.isHidden(custom)) return emptyList()
        if (words.any(HiddenCandidates::isHidden) || PinnedCandidates.words(context, code).isNotEmpty() ||
            org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions.find(code) != null) return emptyList()
        return words
    }

    internal fun selectPendingWord(beforeSpace: Long): Boolean {
        val page = pendingWordPage ?: return false
        // A visible pending page owns this space. On a stale ticket, never fall
        // through to the native leader of a shorter, unrelated prefix.
        if (!page.current(beforeSpace) || page.code != preeditComponent.pendingSelectionCode()) return false
        selectPendingWord(page, PENDING_WORD_INDEX, page.words.first(), beforeSpace)
        return true
    }

    private fun selectPendingWord(
        page: PendingWordPage, index: Int, word: String, epoch: Long = service.keyDispatchEpoch,
    ): Boolean {
        if (page !== pendingWordPage) return false
        val code = preeditComponent.pendingSelectionCode()
        if (!validPendingEditor() || !page.current(epoch) || code != page.code ||
            !page.accepts(index, word, code, earlyWords(code, epoch), adapter.candidates, adapter.nativeIndices)) {
            forgetPendingWord()
            requestRender()
            return false
        }
        forgetPendingWord()
        return selection.commitPendingWord(index, word, code).also { if (!it) requestRender() }
    }

    private fun pendingWordTap(index: Int, word: String): () -> Unit {
        val page = pendingWordPage
        return {
            if (page != null) selectPendingWord(page, index, word)
        }
    }

    internal fun selectLocalPinyinHead(): Boolean {
        if (panelPreedit.isEmpty()) return false
        if (publication.code != panelPreedit) flushStripForSpace()
        return publication.code == panelPreedit && selection.selectLocalPinyinHead()
    }
    internal fun selectEditedPhrase(phrase: String) = selection.selectEditedPhrase(phrase)
    override fun selectionAction(index: Int, text: String) = selection.selectionAction(index, text)

    private val fillStyle by AppPrefs.getInstance().keyboard.horizontalCandidateStyle

    /**
     * F4: resolved per read, not cached with `by lazy`.
     *
     * In split-screen and freeform windows the IME view is resized (and may rotate) without the
     * process or this component being recreated. A lazy value captured the orientation at first
     * render, so after a rotation the expanded grid kept the portrait span count and laid chips
     * out for the wrong width; the same bug appeared when dragging a freeform window across.
     */
    private val maxSpanCountPref
        get() = AppPrefs.getInstance().keyboard.run {
            if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
                expandedCandidateGridSpanCount
            else
                expandedCandidateGridSpanCountLandscape
        }

    private var layoutMinWidth = 0
    private var layoutFlexGrow = 1f

    // P0-3：停留时长信号（翻页前在同一页停留多久）。
    private val dwell = CandidateDwell()

    /**
     * Item 89: a single keystroke can publish local candidates, deliver an engine candidate event
     * and change the strip width in the same frame. Rendering is coalesced onto the next animation
     * frame so the strip does that work once instead of once per event.
     */
    private val touchGate = CandidateTouchGate()
    private val queryFrame = StripQueryFrame()
    private val drawQueue = StripDrawQueue()

    private fun requestRender() = scheduleStrip(false)

    private fun scheduleStrip(ready: Boolean) {
        if (touchGate.deferRender()) return
        val empty = adapter.itemCount == 0
        val prompt = view.isAttachedToWindow && (
            (ready && (empty || adapter.nativeIndices.firstOrNull() == NineKeyLocalCandidates.PLACEHOLDER_INDEX)) ||
                (empty && (preeditComponent.pendingSpelling.length == 1 ||
                    panelPreedit.length == 1 || NineKeyLocalCandidates.code()?.length == 1))
            )
        val action = drawQueue.request(prompt)
        if (action == StripDrawQueue.Action.KEEP) return
        if (action == StripDrawQueue.Action.UPGRADE) view.removeCallbacks(renderFrame)
        else if (BuildConfig.DEBUG) queuedAt = System.nanoTime()
        // Re-read spelling, page and editor at execution. Do not rank inline during key dispatch.
        if (action == StripDrawQueue.Action.FRAME || !view.post(renderFrame)) view.postOnAnimation(renderFrame)
    }

    private var queuedAt = 0L
    private val renderFrame = Runnable {
        if (!drawQueue.consume()) return@Runnable
        // DOWN may arrive between posting and running this frame.
        if (touchGate.deferRender()) return@Runnable
        if (BuildConfig.DEBUG) {
            NineKeyPerf.recordMicros("strip.wait", (System.nanoTime() - queuedAt) / 1_000L)
            NineKeyPerf.timedMicros("strip.render") { renderCandidates() }
            if (!AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()) NineKeyPerf.notePublish()
        } else renderCandidates()
    }

    /** Space may arrive after the new spelling but before the strip's frame callback. */
    internal fun flushStripForSpace() {
        if (!drawQueue.scheduled) return
        view.removeCallbacks(renderFrame)
        renderFrame.run()
    }

    // Last engine page, kept so the strip can re-render after a pin reorder without a new
    // engine event.
    // Base order is what the engine sent; engineTexts/engineIndices are the displayed order after
    // item 34's session pin reordering. Keeping both lets unpin restore the original order.
    private val stableStrip = StableStrip()
    private var engineBaseTexts: Array<String> = emptyArray()
    private var engineBaseIndices: IntArray = IntArray(0)
    private var engineTexts: Array<String> = emptyArray()
    private var engineIndices: IntArray = IntArray(0)
    private var engineTotal = 0

    /** §12：renderCandidates 入口的引擎/合并候选真数，用于和 adapter.total 对照。 */
    private var lastRenderTotal = 0

    /** G82: 上一次真正渲染进 adapter 的页码，用来在翻页时把列表滚回第一枚。 */
    private val publication = StripPublication()

    /** R1: code of the strip currently rendered, used to record and boost personal choices. */
    private var lastCode: String = ""

    /** Item 34: words pinned to the first positions for the current composition only. */
    private val pinnedCandidates = LinkedHashSet<String>()

    /**
     * 26 键增强（m07089）：邻键纠错、T9 英文与 emoji 建议都使用键盘本地负索引，
     * 与九键的 -1-position 区间分开，避免点到候选栏时误走 NineKeyLocalCandidates.commit。
     */
    private val auxIndexBase = -100_000
    private val emojiAuxIndex = EMOJI_AUX_INDEX

    /**
     * G13：上屏词的 emoji 建议 chip。独立下标，与简拼/纠错 aux 区间、拼音 emoji 建议
     * （[emojiAuxIndex]）和常驻 😊 入口（[CandidateEmoji.ENTRY_INDEX]）都不冲突。
     */
    private val emojiRecommendIndex = -99_997
    private val arithmeticCommittedIndex = -99_996
    private val contextualUnitIndex = -99_995
    private var contextualUnitOffer: FcitxInputMethodService.ContextualUnitOffer? = null
    private var latinRawPreedit = ""

    private fun latinPanelVisible(): Boolean = LatinCandidates.visiblePanelMatches(
        latinRawPreedit, panelPreedit, preeditComponent.nativeCompositionForCursor,
        preeditComponent.composingTextForMagnifier, preeditHadCommittedPart,
        PreeditLifecycle.enginePreeditVisible(latinRawPreedit)
    )
    private var englishMode = false
    private var doublePinyin = false

    /** Last preedit the panel reported; used to re-run spelling after the lexicon loads. */
    private var panelPreedit = ""

    /**
     * m02074: 26 键 partial commit 后，引擎 preedit 可能仍带着已上屏的部分。
     * 候选查询、排序键与占位都用「剩余拼音」，绝不把整段再查一次。
     */
    private val preeditRemainder = PreeditRemainderTracker()

    /**
     * m02287: true when the panel preedit dropped an already-committed head this composition
     * (partial commit), so the engine candidates describe the remainder instead of the whole run.
     */
    private var preeditHadCommittedPart = false

    /**
     * m02387 B: the last Chinese segment committed out of this composition and the code that
     * produced it. Candidates that re-spell that head for a remainder which does not contain its
     * pinyin (候选 → 候选输出 for `shuchu`) are dropped before layering.
     */
    private val continuation = SegmentContinuation()
    internal fun remainingChoice(): String? {
        continuation.remaining(panelPreedit)?.let { return it }
        if (!preeditHadCommittedPart || lastCommittedCode.isEmpty() || panelPreedit.isEmpty()) return null
        val prefix = lastCommittedSegment.filter { it in '㐀'..'鿿' }
        if (prefix.isEmpty()) return null
        val full = lastCommittedCode + panelPreedit
        val readings = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
        val phrase = readings.exactWords(full).firstOrNull { it.startsWith(prefix) && it.length > prefix.length }
            ?: return null
        val split = readings.readingOf(phrase, full)?.split(' ') ?: return null
        if (split.take(prefix.length).joinToString("") != lastCommittedCode) return null
        return phrase.drop(prefix.length)
    }
    private var lastCommittedSegment = ""
    private var lastCommittedCode = ""

    private val enhancementPrefs
        get() = context.getSharedPreferences(CandidateEnhancements.PREF_FILE, Context.MODE_PRIVATE)

    /** 二.7：😊 入口 chip 上显示的最近表情（只读快照，取用时从偏好读一次）。 */
    private var recentEmoji: List<String> = emptyList()

    /**
     * G84 读联系人的注入点。生产实现复用 [ContactsSuggestion] 现成的开关/权限/缓存通路；
     * 测试不走联系人库，直接给假数据。
     */
    internal var contactsProvider: () -> List<Pair<String, String>> = {
        ContactsSuggestion.getInstance(context).phonePairs()
    }

    private val windowManager: InputWindowManager by manager.must()

    private fun applyPinnedOrder(resetVisible: Boolean = true) {
        if (resetVisible) stableStrip.reset()
        val code = NineKeyLocalCandidates.code() ?: panelPreedit
        val persistent = PinnedCandidates.words(context, code)
        val pinned = LinkedHashSet<String>(persistent.size + pinnedCandidates.size)
        pinned.addAll(persistent)
        pinned.addAll(pinnedCandidates)
        if (pinned.isEmpty() || engineBaseTexts.isEmpty()) {
            engineTexts = engineBaseTexts
            engineIndices = engineBaseIndices
            return
        }
        val order = ArrayList<Int>(engineBaseTexts.size)
        val used = BooleanArray(engineBaseTexts.size)
        pinned.forEach { pinnedWord ->
            val index = engineBaseTexts.indices.firstOrNull { !used[it] && engineBaseTexts[it] == pinnedWord }
            if (index != null) {
                used[index] = true
                order.add(index)
            }
        }
        for (i in engineBaseTexts.indices) if (!used[i]) order.add(i)
        engineTexts = Array(order.size) { engineBaseTexts[order[it]] }
        engineIndices = IntArray(order.size) { engineBaseIndices[order[it]] }
    }

    @Volatile private var candidateRevision = 0L
    /** The IME view can hide without a new editor session; never carry suggestions across it. */
    internal fun onEditorHidden() {
        forgetPendingWord()
        queryFrame.reset()
        preeditComponent.clearPendingKeys()
        touchGate.end()
        queries.clearCorrections()
        queries.contextPreviousText = null
        clearEmojiExpiry()
    }

    private var menuRequest = 0L
    private fun dismissCandidateActions() {
        menuRequest++
        candidateActionMenu?.dismiss(); candidateActionMenu = null
    }

    override fun onStartInput(info: android.view.inputmethod.EditorInfo, capFlags: org.fcitx.fcitx5.android.core.CapabilityFlags) {
        continuation.clear()
        clearEmojiExpiry()
        touchGate.end()
        passwordField = PasswordFieldPolicy.isPassword(info)
        NineKeyLocalCandidates.clear()
        recentEmoji = runCatching { RecentEmoji.recent(context) }.getOrDefault(emptyList())
        resetComposition()
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        if (!empty) return
        resetComposition()
    }

    // Starting a different editor resets the broadcast empty flag without sending an empty
    // event. Drop the old native page and the exposed snapshot on both paths, before redraw.
    private fun resetComposition() {
        forgetPendingWord()
        org.fcitx.fcitx5.android.input.candidates.KeyTouchEvidence.clear()
        clearPreviewCheck()
        candidateRevision++
        stableStrip.reset()
        dismissCandidateActions()
        paging.resetDeepCandidates()
        queries.clearCandidateRefinements()
        dwell.clear()
        pinnedCandidates.clear()
        queries.englishWords = emptyArray()
        queries.englishPreedit = ""
        paging.stripPage = 0
        paging.pendingEnginePage = null
        panelPreedit = ""
        latinRawPreedit = ""
        preeditHadCommittedPart = false
        contextualUnitOffer = null
        preeditRemainder.reset()
        lastCode = ""
        lastCommittedSegment = ""
        lastCommittedCode = ""
        ranking.auxChipTypes.clear()
        ranking.auxChipConfidences.clear()
        queries.contextPreviousText = null
        queries.contacts.clearContacts()
        clearEnginePage()
        gridQuality = null
        gridDefer = null
        publication.clear()
        emitRemainderIfChanged()
        requestRender()
    }

    private fun clearEnginePage() {
        engineBaseTexts = emptyArray()
        engineBaseIndices = IntArray(0)
        engineTexts = engineBaseTexts
        engineIndices = engineBaseIndices
        engineTotal = 0
    }

    internal fun onScriptChanged() {
        // Rebuild mixed rows whose labels may now coincide, and rebind surviving tickets.
        if (panelPreedit.isNotEmpty()) requestRender()
        if (adapter.itemCount > 0) adapter.notifyDataSetChanged()
    }

    internal fun nineKeySelection(index: Int, raw: String) = selection.nineKeySelection(index, raw)

    internal fun candidateText(index: Int, raw: String): String {
        if (!NineKeyScript.isTraditional || englishMode || t9EnglishActive()) return raw
        val literal = queries.contacts.isLiteral(raw) || ranking.chipTypeOf(index, raw) == CandidateChipType.CONTACT
        return NineKeyScript.candidate(context, raw, index, literal)
    }

    override fun onImeUpdate(ime: org.fcitx.fcitx5.android.core.InputMethodEntry) {
        val nextEnglish = ime.languageCode?.startsWith("en") == true
        englishMode = nextEnglish
        doublePinyin = ime.uniqueName == "shuangpin"
        if (nextEnglish || doublePinyin) {
            queryFrame.reset()
            queries.contextPreviousText = null
            queries.clearCandidateRefinements()
        }
        if (doublePinyin) {
            queries.clearCorrections()
            queries.contacts.clearContacts()
        }
        if (!englishMode) {
            queries.englishWords = emptyArray()
            queries.englishPreedit = ""
        } else {
            queries.clearCorrections()
            // 17.4 contacts chips are a Chinese-input aid as well.
            queries.contacts.clearContacts()
        }
        requestRender()
    }

    /**
     * 26 键邻键纠错：只在 ASCII、长度 >= 2 的 preedit 上做，去抖 120 ms，每帧最多 8 条。
     * 引擎查询是只读的 sentenceCandidates；结果只追加在精确/简拼之后，不改引擎顺序。
     */
    override fun onClientPreeditUpdate(data: FormattedText) {
        // The service and view collect the event independently; render on the next frame.
        if (englishMode || latinRawPreedit.isNotEmpty()) requestRender()
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        // m02074: 长串拼音里若前几个音节已经上屏，引擎 preedit 可能仍是「已上屏 + 剩余」的整串。
        // 之后所有查询（简拼/拼写/联系人/统一源/纠错）与 lastCode 只能用剩余拼音。
        latinRawPreedit = data.preedit.toString()
        val rawPreedit = latinRawPreedit.trim()
        val preedit = if (t9EnglishActive()) {
            preeditRemainder.reset()
            preeditHadCommittedPart = false
            rawPreedit
        } else {
            val remainder = preeditRemainder.update(rawPreedit)
            // m02387 B: while the engine keeps "committed hanzi + remainder", remember the head.
            if (remainder != rawPreedit) {
                val head = rawPreedit.takeWhile { it.code in 0x4E00..0x9FFF || it.isWhitespace() }
                    .trim()
                if (head.isNotEmpty()) lastCommittedSegment = head
            }
            if (lastCommittedSegment.isNotEmpty() && preeditRemainder.committedCode.isNotEmpty()) {
                lastCommittedCode = preeditRemainder.committedCode
            }
            // m02287: the engine already answered for the remainder; remember that this frame's
            // Chinese candidates belong to the REMAINDER layer instead of the whole-run layers.
            preeditHadCommittedPart = remainder != rawPreedit
            remainder
        }
        // m03074 2: every 26-key path (engine ranking, phrases, abbreviation, correction) must
        // decode against the remainder only. The tracker already shrank committed pinyin; this
        // pass also drops numbers/mixed leftovers, so the full run can never leak in again.
        val contracted = ExpandedDedup.pinyinQuery(PreeditRemainder.afterLastHanzi(preedit))
        val newPreedit = if (doublePinyin) DoublePinyinStrip.remaining(preedit)
            else contracted.ifEmpty { preedit }
        if (!doublePinyin && preeditHadCommittedPart && !englishMode && !t9EnglishActive()) {
            val prefix = rawPreedit.takeWhile { it in '㐀'..'鿿' }
            val corrected = continuation.missingOnset(prefix, newPreedit) { word, code ->
                org.fcitx.fcitx5.android.input.candidates.CommonReadings.current.readingOf(word, code)
            }
            continuation.update(corrected ?: newPreedit, prefix, null)
            if (corrected != null) service.repairPartialOnset(prefix, rawPreedit, corrected)
        } else if (newPreedit != panelPreedit) continuation.clear()
        // G82：候选内容随 preedit 变化，折叠态旧页码可能指向新列表的中段，直接回第一页。
        if (newPreedit != panelPreedit) {
            // AndroidFrontend publishes the panel before the corresponding
            // bulk page. A render can land in between. Never score the old
            // page against this spelling or allow its stale selection tickets.
            if (!englishMode && !doublePinyin && newPreedit.isNotEmpty() &&
                NineKeyLocalCandidates.preedit() == null && !NineKeyLocalCandidates.hasLocalChips()) {
                candidateRevision++
                clearEnginePage()
            }
            stableStrip.reset()
            paging.resetDeepCandidates()
            val incoming = newPreedit.takeIf { !doublePinyin && !englishMode && !preeditHadCommittedPart &&
                NineKeyLocalCandidates.preedit() == null && !t9EnglishActive() && !passwordFieldNow() }
            queries.clearCandidateRefinements(incoming)
            if (newPreedit.isEmpty()) queries.contextPreviousText = null
            requestRender()
            paging.stripPage = 0
            paging.pendingEnginePage = null
        }
        panelPreedit = newPreedit
        if (doublePinyin) {
            queryFrame.reset()
            requestRender()
            return
        }
        if (!englishMode && !preeditHadCommittedPart && !t9EnglishActive() && !passwordFieldNow() &&
            NineKeyLocalCandidates.preedit() == null && !preeditComponent.awaitingSuffix(newPreedit) &&
            newPreedit.length >= 5) queries.corrections(newPreedit, true)
        emitRemainderIfChanged()
        if (t9EnglishActive()) {
            queries.scheduleEnglish(preedit)
            // 二.4 / 17.4 only apply to the 26-key Chinese path.
            queries.scheduleSpell(preedit, eligible = false)
            queries.contacts.clearContacts()
            requestRender()
            return
        }
        queries.englishWords = emptyArray()
        queries.englishPreedit = ""
        if (englishMode || preedit.length < 2 || preeditHadCommittedPart || NineKeyLocalCandidates.preedit() != null) {
            queryFrame.reset()
            queries.contacts.scheduleContacts(preedit)
            queries.scheduleWordQueries(panelPreedit)
        } else {
            queryFrame.panel(preedit)
            requestRender()
        }
    }

    /**
     * T9 英文只在九键英文布局里生效：26 键英文没有九键本地候选 bus，
     * `NineKeyLocalCandidates.code()` 为空，避免把 t9-en 结果混进 26 键英文。
     */
    private fun t9EnglishActive(): Boolean =
        englishMode && NineKeyLocalCandidates.code() != null

    internal fun expandedLetter(): String? = panelPreedit.takeIf {
        !englishMode && !t9EnglishActive() && NineKeyLocalCandidates.preedit() == null &&
            it.length == 1 && it[0] in 'a'..'z'
    }

    /**
     * 二.7: opens the existing emoji picker window (60+ glyphs, own recents tab). Tapping the 😊
     * chip therefore expands a grid without adding another popup class to the strip.
     */
    private fun openEmojiPicker() {
        runCatching { windowManager.attachWindow(PickerWindow.Key.Emoji) }
            .onFailure { Timber.w(it, "emoji picker could not be shown") }
    }

    // Since expanded candidate window is created once the expand button was clicked,
    // we need to replay the last offset
    /**
     * m05416: the dropdown must follow the remaining code while the user keeps typing, not only
     * when the strip re-lays out. The signal carries the current remainder (empty = whole run).
     */
    private val _remainderSignal = MutableSharedFlow<String>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    val remainderSignal = _remainderSignal.asSharedFlow()

    private var lastRemainderEmitted: String? = null

    private fun emitRemainderIfChanged() {
        val remainder = ExpandedDedup.pinyinQuery(PreeditRemainder.afterLastHanzi(panelPreedit))
        if (remainder == lastRemainderEmitted) return
        lastRemainderEmitted = remainder
        _remainderSignal.tryEmit(remainder)
    }

    private val _expandedCandidateOffset = MutableSharedFlow<Int>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    val expandedCandidateOffset = _expandedCandidateOffset.asSharedFlow()

    /**
     * Re-publish the offset before the expanded window attaches. The window replays the last
     * emitted value, and that value can be stale (0 emitted while the strip had no chip), which
     * used to collapse the window the instant it opened.
     */
    private var lastLaidOutStripTexts = emptySet<String>()
    private val lastSnapshotTexts get() = publication.frame.texts
    private val lastSnapshotIndices get() = publication.frame.ids
    private val candidateSession get() = publication.session

    private var qualityCode = ""
    private var gridQuality: ((String) -> Boolean)? = null
    private var gridDefer: ((String) -> Boolean)? = null
    internal fun deferFor(code: String) = gridDefer?.takeIf { code == qualityCode }

    internal fun qualityFor(code: String) = gridQuality?.takeIf { code == qualityCode }

    fun snapshotTexts(): List<String> = lastSnapshotTexts.toList()

    /**
     * m02745: the single description of the strip frame (typed chips included).
     *
     * The expanded window renders [CandidateSnapshot.items] first and continues with engine pages,
     * so the dropdown is always a superset of the bar and never re-queries a different list.
     */
    internal fun snapshot(): CandidateSnapshot = CandidateSnapshot(
        preedit = lastCode,
        remainder = ExpandedDedup.pinyinQuery(PreeditRemainder.afterLastHanzi(panelPreedit)),
        items = publication.frame.items,
    )

    /**
     * m02287: the merged, layer-ordered candidate texts of the latest frame. The expanded
     * window consumes this instead of re-querying the engine, so strip and dropdown show exactly
     * one ordering (SENTENCE → REMAINDER → PREFIX → ABBREV → CORRECTION → LATIN → EMOJI).
     */
    internal fun currentRankedTexts(): List<String> = lastSnapshotTexts.toList()

    // INVISIBLE retains each word's geometry, original click binding and scroll anchor.
    // This is the picker action only: it must never hide an emoji suggestion or a word.
    private var gridPicker: CandidateViewHolder? = null

    internal fun restoreGridPicker() {
        val old = gridPicker ?: return
        gridPicker = null
        old.itemView.visibility = View.VISIBLE
    }

    internal fun placeGridPicker(entry: Pair<String, Int>?): Boolean {
        if (entry == null) {
            restoreGridPicker()
            return false
        }
        val last = adapter.itemCount - 1
        val holder = view.findViewHolderForAdapterPosition(last) as? CandidateViewHolder
        if (wordMode != HandleMode.ENABLED || englishMode || paging.deepActive || paging.stripPage != 0 ||
            last < 2 || holder == null || holder.bindingAdapter !== adapter ||
            holder.bindingAdapterPosition != last || !CandidateEmoji.isEntry(entry.second) ||
            holder.idx != entry.second || holder.text != entry.first ||
            !CandidateLongPressIdentity.matches(last, entry.second, entry.first, adapter.nativeIndices, adapter.candidates)
        ) {
            restoreGridPicker()
            return false
        }
        if (gridPicker === holder) return true
        restoreGridPicker()
        if (!holder.itemView.isShown || holder.itemView.isPressed ||
            view.scrollState != RecyclerView.SCROLL_STATE_IDLE || touchGate.deferRender()) return false
        holder.itemView.visibility = View.INVISIBLE
        gridPicker = holder
        return true
    }

    /** Complete layout slots, including the temporary picker slot. The static grid moves
     * its picker only after ordinary text deduplication has found nothing else to show. */
    internal fun visibleStripTexts(): Set<String> {
        if (wordMode != HandleMode.ENABLED) return emptySet()
        val first = layoutManager.findFirstCompletelyVisibleItemPosition()
        val last = layoutManager.findLastCompletelyVisibleItemPosition()
        if (first < 0 || last < first) return emptySet()
        return (first..last).mapNotNullTo(HashSet()) { adapter.candidates.getOrNull(it) }
    }

    /**
     * D4-A: the remaining pinyin of the composition, i.e. what the engine must be asked for when
     * the dropdown opens.
     *
     * The panel preedit may still start with the hanzi the user already committed
     * (`候选shu chu`); [preeditRemainder][PreeditRemainder] has already trimmed the tracked copy in
     * [onInputPanelUpdate], so only the letters after the last hanzi are returned (`shuchu`).
     * An empty result means "no remainder" and the caller keeps the old behaviour.
     */
    internal fun currentRemainderPreedit(): String {
        val raw = panelPreedit
        if (raw.isBlank()) return ""
        return ExpandedDedup.pinyinQuery(PreeditRemainder.afterLastHanzi(raw))
    }

    fun snapshotIndices(): List<Int> = lastSnapshotIndices.toList()

    fun snapshotTotal(): Int = publication.frame.total

    /**
     * v0.5.8：邮箱后缀行是否正在显示。展开窗据此绕过拼音噪声过滤——`@` 上屏后引擎
     * remainder 仍可能非空，按拼音规则会把 `qq.com` 这类拉丁文本当成噪声丢掉，展开窗
     * 于是只显示「没有更多候选」。
     */
    internal fun emailChipsShown(): Boolean = paging.emailPageChips.isNotEmpty()

    /** v0.5.8：本次 `@` 会话的完整 8 个后缀，不受候选条当前页切片影响。 */
    internal fun emailChipsAll(): List<String> = paging.emailPageChips.toList()

    /** v0.5.8：完整后缀对应的原生下标；点击仍按 `index <= auxIndexBase` 走 commitAuxiliary。 */
    internal fun emailChipIndices(): IntArray =
        StripPublication.emailIndices(paging.emailPageChips.size)

    fun resyncExpandedOffset() {
        if (!view.isAttachedToWindow || view.windowToken == null) return
        _expandedCandidateOffset.tryEmit(expandedOffset(view.childCount))
    }

    /**
     * Item 112: the expanded window mirrors the keyboard-local list only when that list has more
     * entries than the strip offset. Without this clamp, two local choices that both fit on the
     * strip show the arrow but open an empty engine pager (engine total is 0 for nine-key runs).
     */
    private fun expandedOffset(childCount: Int): Int {
        // Hidden chips still occupy layout slots, but the grid must include their candidates.
        if (wordMode != HandleMode.ENABLED) return 0
        val local = NineKeyLocalCandidates.expandedTexts()
        // Only pure keyboard-owned runs need the clamp; when the engine also has a pager, its
        // offset must stay in sync with what the strip already shows.
        return if (engineTotal == 0 && local.size > 1 && childCount >= local.size) {
            local.size - 1
        } else {
            childCount
        }
    }

    /**
     * §12：展开箭头的唯一发布点。total 用翻页总量（stripPageItems），strip 用当前页条数，
     * 与 ◀ ▶ 翻页同一口径；nine-key 本地候选仍走 showExpandButtonForRun 的本地分支。
     */
    private fun publishExpandState(total: Int, stripCount: Int) {
        val localTexts = NineKeyLocalCandidates.expandedTexts()
        val nineKeyLocalActive = NineKeyLocalCandidates.preedit() != null || localTexts.isNotEmpty()
        // §12：26 键不再玩「必须溢出」的取数游戏——组合中只要有候选就给展开入口；
        // 九键本地候选仍按 CandidateStripPolicy 的本地规则（>1 才展开）。
        val hasMore = if (nineKeyLocalActive) {
            CandidateStripPolicy.showExpandButtonForRun(
                nineKeyLocalActive = true,
                localExpandedCount = localTexts.size,
                engineTotal = total,
                stripCount = stripCount,
                wordMode = wordMode
            )
        } else {
            total > 0 || (stripCount > 0 &&
                adapter.nativeIndices.singleOrNull() != NineKeyLocalCandidates.PLACEHOLDER_INDEX)
        }
        if (android.util.Log.isLoggable("SeeseaFrames", android.util.Log.DEBUG)) {
            Timber.d(
                "candidates expandable=%b total=%d renderTotal=%d strip=%d pages=%d slot=%s",
                hasMore, total, lastRenderTotal, stripCount,
                CandidateStripPaging.pageCount(total, paging.stripPageCapacity),
                bar.expandSlotDebug()
            )
        }
        bar.expandButtonStateMachine.push(
            ExpandedCandidatesUpdated,
            ExpandedCandidatesEmpty to !hasMore
        )
    }

    private fun refreshExpanded(childCount: Int, fromLayout: Boolean = false) {
        // The candidate strip can still receive a local-candidate change while its window is
        // being torn down (nine-key clears its buffer from onDetachedFromWindow). Posting an
        // expansion event then makes the expanded window attach onto a detached parent.
        if (!view.isAttachedToWindow || view.windowToken == null) return
        // Re-layout alone must not reset an open grid to the top. Re-emit only when the words
        // that the grid needs to exclude change.
        Timber.i("strip refreshExpanded child=%d fromLayout=%s local=%d", childCount, fromLayout, NineKeyLocalCandidates.texts().size)
        val laidOutTexts = visibleStripTexts()
        if (!fromLayout || laidOutTexts != lastLaidOutStripTexts) {
            lastLaidOutStripTexts = laidOutTexts
            _expandedCandidateOffset.tryEmit(expandedOffset(childCount))
        }
        publishExpandState(adapter.total, childCount)
    }

    val adapter: HorizontalCandidateViewAdapter by lazy {
        object : HorizontalCandidateViewAdapter(theme) {
            override fun onViewRecycled(holder: CandidateViewHolder) {
                if (gridPicker === holder) {
                    restoreGridPicker()
                    lastLaidOutStripTexts = emptySet()
                }
                super.onViewRecycled(holder)
            }

            override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                if (gridPicker === holder && (!CandidateEmoji.isEntry(holder.idx) || position != itemCount - 1)) {
                    restoreGridPicker()
                    lastLaidOutStripTexts = emptySet()
                }
                val index = holder.idx
                val expected = holder.text
                // 三.1: typed chips are drawn with a short prefix; `expected` stays
                // raw so tap, pin, favorite and the expanded window never see the prefix.
                val type = ranking.chipTypeOf(index, expected)
                val displayed = candidateText(index, expected)
                holder.itemView.contentDescription = "$displayed ${position + 1}/$itemCount"
                // Item 39: over-long words are shortened for the chip; the full text stays in
                // `expected` and is restored by the long-press menu header.
                holder.ui.text.text = if (index == NineKeyLocalCandidates.PLACEHOLDER_INDEX) {
                    // The pending spelling has no selection ticket. Show its complete live form.
                    expected
                } else CandidateChipTypes.decorate(
                    CandidateSyllableText.ellipsize(displayed), type
                )
                holder.ui.text.paint.isFakeBoldText = false
                holder.ui.text.setTextColor(ThemeManager.prefs.fontInk(theme.barInk))
                if (type != CandidateChipType.NORMAL) {
                    val label = StripPresentation.chipTypeLabelRes(type)?.let { context.getString(it) }
                    // Keep correction confidence available to screen readers without tinting the candidate.
                    val strength = if (type == CandidateChipType.SPELL) {
                        val percent = (ranking.chipConfidenceOf(index) * 100).toInt().coerceIn(0, 100)
                        context.getString(R.string.candidate_spell_confidence, percent)
                    } else {
                        null
                    }
                    holder.itemView.contentDescription = listOfNotNull(
                        label,
                        strength,
                        holder.itemView.contentDescription
                    ).joinToString(" ")
                }
                // Measure after decoration and density padding.
                holder.itemView.updateLayoutParams<FlexboxLayoutManager.LayoutParams> {
                    minWidth = layoutMinWidth
                    flexGrow = layoutFlexGrow
                }
                applyFirstCandidateWidth(holder, position)
                if (expected.length in 1..2 && expected.all { it in '㐀'..'鿿' }) {
                    val label = holder.ui.text
                    val natural = kotlin.math.ceil(label.paint.measureText(expected) /
                        label.textScaleX.coerceAtLeast(.01f)).toInt() + 2
                    val required = natural + holder.itemView.paddingLeft + holder.itemView.paddingRight
                    holder.itemView.updateLayoutParams<FlexboxLayoutManager.LayoutParams> {
                        minWidth = maxOf(minWidth, required)
                    }
                }
                // Cap by character count to retain the minimum visible choices.
                applyAdaptiveChipWidth(holder)
                if (isPendingWordIndex(index)) {
                    // A lone preview must not fill the row. Its label and tap target
                    // belong in the first slot even before the rest of the page arrives.
                    holder.itemView.updateLayoutParams<FlexboxLayoutManager.LayoutParams> {
                        flexGrow = 0f
                        minWidth = holder.itemView.minimumWidth
                    }
                }
                var select = if (isPendingWordIndex(index)) pendingWordTap(index, expected)
                    else selection.selectionAction(index, expected)
                holder.itemView.setOnClickListener {
                    val expanded = windowManager.currentInputWindow as? BaseExpandedCandidateWindow<*>
                    val local = expanded != null && !NineKeyLocalCandidates.code().isNullOrEmpty()
                    select()
                    if (local && windowManager.currentInputWindow === expanded &&
                        NineKeyLocalCandidates.code().isNullOrEmpty() && NineKeyLocalCandidates.preedit() == null) {
                        windowManager.attachWindow(org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow)
                    }
                }
                installLongPress(holder, index, expected, holder.ui) {
                    if (NineKeyLocalCandidates.hasLocalChips()) select = selection.selectionAction(index, expected)
                }
            }
        }
    }

    private val wordRegion = KeyRef("bar", "words")
    private val wordMode by lazy(LazyThreadSafetyMode.NONE) { KeyBindings.handleMode(context, wordRegion) }

    // Anchor only a provisional word to the letters the user actually typed.
    // Acknowledging a prefix is not a new edit. Other rows still track the panel.
    private fun pressReading(): String =
        if (adapter.nativeIndices.firstOrNull() == PENDING_WORD_INDEX && validPendingEditor())
            preeditComponent.pendingSelectionCode()
        else panelPreedit

    private fun wordPressCurrent() = touchGate.matches(
        service.inputSessionId, service.directEditGeneration, pressReading(),
        NineKeyLocalCandidates.code(), NineKeyLocalCandidates.preedit()
    )

    private fun releaseWordPress() {
        if (touchGate.end()) view.post { requestRender() }
    }

    private fun installLongPress(holder: CandidateViewHolder, index: Int, text: String, ui: CandidateItemUi, capture: () -> Unit) {
        val view = holder.itemView
        (view.getTag(R.id.candidate_long_press_binding) as? CandidatePress)?.let(view::removeCallbacks)
        view.setTag(R.id.candidate_long_press_binding, null)
        CandidateLongPressAccessibility.clear(view)
        view.setOnTouchListener(null)
        if (isPendingWordIndex(index) || index == NineKeyLocalCandidates.PLACEHOLDER_INDEX || index == arithmeticCommittedIndex ||
            index == contextualUnitIndex) return
        lateinit var press: CandidatePress
        val owner = service.inputSessionId
        val connection = service.currentInputConnection
        fun bindingCurrent(): Boolean =
            view.getTag(R.id.candidate_long_press_binding) === press &&
                holder.bindingAdapter === adapter &&
                CandidateLongPressIdentity.matches(holder.bindingAdapterPosition, index, text, adapter.nativeIndices, adapter.candidates) &&
                owner == service.inputSessionId && connection === service.currentInputConnection &&
                service.isInputViewShown && view.isAttachedToWindow && view.isShown
        fun openBasic() {
            // 二.7：😊 入口的「长按展开」与点击同一出口，长按也只打开表情窗，不出候选菜单。
            if (CandidateEmoji.isEntry(index)) {
                openEmojiPicker()
            } else {
                showCandidateActionMenu(index, text, ui)
            }
        }
        press = CandidatePress(view, { candidateRevision }, ::bindingCurrent, ::openBasic)
        view.setTag(R.id.candidate_long_press_binding, press)
        if (CandidateEmoji.isEntry(index) || CandidateMenuPolicy.reactsToLongPress(text, passwordFieldNow(), false)) {
            CandidateLongPressAccessibility.bind(view,
                current = { press.current() && (CandidateEmoji.isEntry(index) ||
                    CandidateMenuPolicy.reactsToLongPress(text, passwordFieldNow(), false)) },
                activate = press::activate)
        }
        press.onPress = capture
        bar.controls.bind(view, wordRegion, native = { press.onTouch(view, it) },
            capture = capture, current = { bindingCurrent() && wordPressCurrent() },
            onSettled = ::releaseWordPress, original = { gesture ->
                when (gesture) {
                    KeyGesture.TAP -> view.performClick()
                    KeyGesture.HOLD -> press.activate()
                    KeyGesture.LEFT -> paging.pageCandidates(1)
                    KeyGesture.RIGHT -> paging.pageCandidates(-1)
                    else -> Unit
                }
            })
    }

    val layoutManager: FlexboxLayoutManager by lazy {
        object : FlexboxLayoutManager(context) {
            override fun canScrollVertically() = false
            override fun canScrollHorizontally() = false
            override fun onLayoutCompleted(state: RecyclerView.State) {
                super.onLayoutCompleted(state)
                refreshExpanded(this.childCount, fromLayout = true)
            }
            // no need to override `generate{,Default}LayoutParams`, because HorizontalCandidateViewAdapter
            // guarantees ViewHolder's layoutParams to be `FlexboxLayoutManager.LayoutParams`
        }
    }

    private val dividerDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val intrinsicSize = max(1, context.dp(1))
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            theme.bind(paint) { target, palette -> target.color = palette.dividerColor }
        }
    }

    private val groupDecoration by lazy { CandidateGroupDecoration(dividerDrawable) { theme.iceKeyboardPalette() != null } }

    private val spellPreferences by lazy { context.getSharedPreferences(SpellSuggest.PREFS_NAME, Context.MODE_PRIVATE) }
    private val spellPreferenceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SpellSuggest.PREF_ENABLED) {
            queries.scheduleWordQueries(panelPreedit)
        }
    }

    override val view by lazy {
        object : RecyclerView(context) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                // Disabling a ViewGroup alone does not prevent dispatch to its children.
                if (wordMode == HandleMode.OFF) return true
                val action = ev.actionMasked
                if (action == MotionEvent.ACTION_DOWN) {
                    touchGate.begin(service.inputSessionId, service.directEditGeneration, pressReading(),
                        NineKeyLocalCandidates.code(), NineKeyLocalCandidates.preedit())
                }
                // Keep the row still for re-ranking, but abandon a tap after a real edit.
                // Native ticket and long-press revision checks still apply independently.
                val cancel = action == MotionEvent.ACTION_UP && !wordPressCurrent()
                val handled = if (cancel) {
                    val copy = MotionEvent.obtain(ev)
                    try {
                        copy.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(copy)
                    } finally {
                        copy.recycle()
                    }
                } else super.dispatchTouchEvent(ev)
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ||
                    (action == MotionEvent.ACTION_DOWN && !handled)
                ) {
                    // Preserve this exact candidate through a user-configured tap sequence.
                    // Ordinary taps still release immediately, including posted performClick.
                    if (!bar.controls.waitingFor(wordRegion)) releaseWordPress()
                }
                return handled
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                if (BuildConfig.DEBUG) NineKeyPerf.attach(context)
                spellPreferences.registerOnSharedPreferenceChangeListener(spellPreferenceListener)
                if (!SpellSuggest.enabled(context)) queries.scheduleSpell(panelPreedit, eligible = false)
                if (panelPreedit.isNotEmpty()) {
                    queries.scheduleWordQueries(panelPreedit)
                    requestRender()
                }
            }

            override fun onDetachedFromWindow() {
                restoreGridPicker()
                touchGate.end()
                queries.clearCandidateRefinements()
                spellPreferences.unregisterOnSharedPreferenceChangeListener(spellPreferenceListener)
                super.onDetachedFromWindow()
            }

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (fillStyle == AutoFillWidth && paging.emailPageChips.isEmpty()) {
                    val maxSpanCount = maxSpanCountPref.getValue().coerceAtLeast(CandidateChipBudget.COMPACT_SPANS)
                    layoutMinWidth = w / maxSpanCount - dividerDrawable.intrinsicWidth
                }
                // U4: the per-position widths depend on the real strip width. Publish it and
                // rebind once it changes (rotation, split screen, unfolded foldable), otherwise
                // the chips would keep the pre-layout widths computed from the display fallback.
                val candidateAdapter = this@HorizontalCandidateComponent.adapter
                candidateAdapter.availableWidth = w
                if (w != oldw && w > 0) {
                    // Cannot rebind synchronously here: this runs inside the layout pass.
                    post {
                        if (candidateAdapter.itemCount > 0) {
                            candidateAdapter.notifyItemRangeChanged(0, candidateAdapter.itemCount)
                        }
                    }
                }
                // #20: the candidate budget is derived from the measured width, but the first
                // render happens before the first layout pass (width == 0, falls back to the
                // maximum). Re-render once the width is known or changes (rotation, split
                // screen, unfolded foldable) so the strip cannot keep the pre-layout budget.
                if (w != oldw) requestRender()
            }

        }.apply {
            id = R.id.candidate_view
            ControlGestures.applyMode(this, wordMode)
            itemAnimator = null
            adapter = this@HorizontalCandidateComponent.adapter
            layoutManager = this@HorizontalCandidateComponent.layoutManager
            addItemDecoration(FlexboxVerticalDecoration(dividerDrawable) { theme.iceKeyboardPalette() != null })
            addItemDecoration(groupDecoration)
            // v0.5.8：邮箱后缀行只能靠本行翻页；OnItemTouchListener 在 RecyclerView 自己的
            // onInterceptTouchEvent 之前收到 MOVE，手指落在子 chip 上也能可靠翻页。
            addOnItemTouchListener(
                CandidateStripSwipeListener(this) { delta -> paging.pageCandidates(delta) }
            )
        }
    }

    /**
     * Single render path: keyboard-local candidates first (negative native index), then the
     * last engine page. Called both by [onCandidateUpdate] and by local-candidate changes.
     */

    /**
     * G13: the one emoji chip this render may append, or null. All suppression lives here so the
     * strip and the snapshot agree: no offer while composing, in the English layout, in a password
     * field, when the strip already carries an emoji chip, or when the same glyph is already shown.
     */
    private fun recommendEmojiChip(texts: Array<String>, indices: IntArray): String? {
        clearEmojiExpiry()
        if (!InputToolPreferences.emojiRecommendEnabled(context)) return null
        if (englishMode || t9EnglishActive() || panelPreedit.isNotEmpty()) return null
        if (PasswordFieldPolicy.isPassword(runCatching { service.currentInputEditorInfo }.getOrNull())) {
            return null
        }
        // The pinyin emoji suggestion owns the emoji slot while it is on screen; the permanent 😊
        // picker entry does not count as a suggestion, only a duplicate of the same glyph does.
        val hasEmojiChip = indices.any { it == emojiAuxIndex }
        if (!EmojiRecommendation.shouldShow(hasEmojiChip, englishMode, panelPreedit)) return null
        val owner = service.inputSessionId
        val connection = service.currentInputConnection ?: return null
        val remaining = EmojiRecommendation.remainingMs(owner, service.directEditGeneration, connection = connection) ?: return null
        val offer = EmojiRecommendation.pendingSuggestion() ?: return null
        if (texts.any { it == offer.emoji }) return null
        val expiry = Runnable {
            emojiExpiry = null
            if (owner == service.inputSessionId && connection === service.currentInputConnection &&
                service.isInputViewShown && view.isAttachedToWindow) requestRender()
        }
        emojiExpiry = expiry
        view.postDelayed(expiry, remaining)
        return offer.emoji
    }

    /**
     * 二.9：段候选文本 → 段序号。用于候选条把同一段的 chip 画进同一分隔组。
     * 只在九键本轮发布了分段计划时有内容；其余情况返回空表（退化为旧分组）。
     */
    private fun segmentGroupsByWord(): Map<String, Int> {
        val chips = runCatching { NineKeyLocalCandidates.segmentChips() }.getOrNull().orEmpty()
        if (chips.isEmpty()) return emptyMap()
        val out = HashMap<String, Int>(chips.size * 2)
        chips.forEach { chip -> out.putIfAbsent(chip.word, chip.sectionIndex) }
        return out
    }

    private fun StripEntries.removeHidden() {
        if (words.none(HiddenCandidates::isHidden)) return
        val visible = HiddenCandidates.visible(words, ids)
        replace(visible.texts, visible.nativeIndices)
    }

    internal fun hasPendingWord() = validPendingEditor() &&
        pendingWordPage?.code == preeditComponent.pendingSpelling &&
        adapter.nativeIndices.firstOrNull() == PENDING_WORD_INDEX

    private fun renderCandidates() {
        val started = System.nanoTime()
        try {
            if (!englishMode && !preeditHadCommittedPart && preeditComponent.awaitingSuffix(panelPreedit)) {
                // Keep a complete, selectable local reading visible even before the engine has a page.
                val visible = pendingWordEditor != null
                renderPendingSpelling()
                if (visible != hasPendingWord()) bar.refreshCandidateStrip()
            } else renderRankedCandidates()
        } finally {
            MainThreadBudget.record("candidates.render", System.nanoTime() - started)
        }
    }

    private fun renderPendingSpelling() {
        // A delayed prefix is never selectable. Only the complete local reading
        // may get a keyboard-owned ticket while the native page catches up.
        val pending = preeditComponent.pendingSpelling
        if (pending.isEmpty() && preeditComponent.awaitingTypedKeys &&
            NineKeyLocalCandidates.preedit() == null && !paging.deepActive) {
            forgetPendingWord()
            if (adapter.itemCount != 0) {
                adapter.updateCandidates(emptyArray(), 0)
                publishExpandState(0, 0)
            }
            return
        }
        val current = adapter.nativeIndices.firstOrNull()
        val showingPending = current == NineKeyLocalCandidates.PLACEHOLDER_INDEX || current == PENDING_WORD_INDEX
        if (pending.isNotEmpty() && NineKeyLocalCandidates.preedit() == null && !paging.deepActive) {
            val words = earlyWords(pending)
            if (words.isEmpty()) {
                if (adapter.itemCount != 0 && !previewDelayed && !showingPending) return
                if (current == NineKeyLocalCandidates.PLACEHOLDER_INDEX && adapter.candidates.singleOrNull() == pending) return
                // Search in the existing debounced worker while the engine still owns
                // only the prefix. Weak or conflicting suggestions must wait for the full page.
                prefetchCorrection(pending)
                forgetPendingWord()
                adapter.updateCandidates(arrayOf(pending), 0, intArrayOf(NineKeyLocalCandidates.PLACEHOLDER_INDEX))
            } else {
                val prior = pendingWordPage
                if (prior != null && prior.current(service.keyDispatchEpoch) &&
                    validPendingEditor() && prior.accepts(PENDING_WORD_INDEX, words.first(),
                        pending, words, adapter.candidates, adapter.nativeIndices)) return
                val page = PendingWordPage(pending, words, service.keyDispatchEpoch)
                pendingWordPage = page
                pendingWordSession = service.inputSessionId
                pendingWordMovement = service.directEditGeneration
                pendingWordEditor = service.currentInputConnection
                // A different spelling can produce identical labels. Rebind their captured page.
                adapter.updateCandidates(words.toTypedArray(), 0, page.indices,
                    rebindWidths = current == PENDING_WORD_INDEX)
            }
            publishExpandState(0, 0)
        }
    }

    private fun visibleLocalWords(): Pair<List<String>, List<PinyinCustomPhrase>> {
        val localTexts = NineKeyLocalCandidates.texts().filterNot(HiddenCandidates::isHidden)
        val localShortcuts = NineKeyLocalCandidates.shortcuts.let { rows ->
            if (rows.isEmpty()) rows else {
                val visible = localTexts.toHashSet()
                rows.filter { it.value in visible }
            }
        }
        val digitRun = NineKeyLocalCandidates.code().orEmpty()
        val attested = if (digitRun.length >= CandidateVariantCollapse.MIN_LENGTH && localTexts.size > 1) {
            val index = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
            CandidateVariantCollapse.attested(localTexts, digitRun, index)
        } else emptySet()
        val local = org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.insert(
            CandidateVariantCollapse.collapse(localTexts, attested = attested), localShortcuts
        )
        return local to localShortcuts
    }

    private fun emailSuggestions(displayIndices: IntArray): List<String> {
        val hasRealChips = displayIndices.any {
            it != NineKeyLocalCandidates.PLACEHOLDER_INDEX &&
                it != CandidateEmoji.ENTRY_INDEX &&
                it != emojiAuxIndex
        }
        return if (panelPreedit.isEmpty() && !hasRealChips) {
            // G85：`zhang@` 之后先给 8 条裸后缀，再接「本地部分补全」的完整地址（≤4 条）。
            // 顺序是追加，既有的 8 条位置不动；分页/total 都按 emailChips.size 算，所以
            // 新 chip 自动计入容量，不会出现「翻页数和实际 chip 数对不上」。
            org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.committedChips() +
                CandidateChipWiring.emailLocalChips(
                    org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.pendingLocalPart()
                )
        } else {
            emptyList()
        }
    }

    private fun prepareEmailPage(emailChips: List<String>): Int {
        val emailShown = emailChips.isNotEmpty()
        // v0.5.8：`@` 后缀行不是引擎候选，容量必须按后缀数量算——引擎 total 此时是 0，拿它
        // 当 max 会算出 0 个位置。按可见容量分页后一次只把一页交给 Flexbox，翻页由
        // pageCandidates 消费；完整 8 个仍留在 snapshot 里给展开窗。
        val emailPageSize = if (emailShown) {
            CandidateStripCapacity.capacity(
                view.width,
                context.dp(CandidateStripCapacity.EMAIL_CHIP_WIDTH_DP),
                emailChips.size,
                context.dp(CandidateStripCapacity.TRAILING_RESERVE_DP)
            ).coerceAtMost(MAX_EMAIL_CHIPS_PER_PAGE)
        } else 0
        if (emailShown) {
            paging.emailPageCount = EmailChipPaging.pageCount(emailChips.size, emailPageSize)
            paging.emailPage = EmailChipPaging.clampPage(paging.emailPage, paging.emailPageCount)
            paging.emailPageChips = emailChips
        } else {
            paging.emailPage = 0
            paging.emailPageCount = 1
            paging.emailPageChips = emptyList()
        }
        return emailPageSize
    }

    private fun appendToolsAndFilter(entries: StripEntries, emailShown: Boolean, localEmpty: Boolean): Boolean {
        // An explicit '=' offers one result for the already-committed expression. It owns this
        // idle row; tapping it appends the result only after the service revalidates the editor.
        val arithmeticOffer = if (panelPreedit.isEmpty() && !emailShown) service.currentArithmeticOffer() else null
        if (arithmeticOffer != null) {
            entries.replace(arrayOf(arithmeticOffer.result), intArrayOf(arithmeticCommittedIndex))
        }
        contextualUnitOffer = if (!emailShown && !t9EnglishActive() && localEmpty) {
            service.contextualUnitOffer(panelPreedit)
        } else null
        contextualUnitOffer?.unit?.display?.let { unit ->
            if (unit !in entries.words) entries.insert(minOf(1, entries.words.size), unit, contextualUnitIndex)
        }
        if (!emailShown && !englishMode && !t9EnglishActive() &&
            !preeditHadCommittedPart && !PasswordFieldPolicy.isPassword(service.currentInputEditorInfo) &&
            InputToolPreferences.emojiRecommendEnabled(context)
        ) {
            val digits = NineKeyLocalCandidates.code().takeIf {
                NineKeyLocalCandidates.preedit() != null
            }
            val face = KaomojiSuggestions.match(panelPreedit, digits, entries.words)
            if (face != null) entries.replace(KaomojiSuggestions.place(entries.words, entries.ids, face))
        }
        // G13：刚上屏的词若与某个 emoji 有稳定关联，就在这一条候选的末尾补一枚建议 chip。
        // 只追加、绝不插队，所以中文/英文/预测候选的位次不变；已有 emoji chip 时整条不出。
        if (!emailShown && arithmeticOffer == null) {
            recommendEmojiChip(entries.words, entries.ids)?.let {
                entries.insert(entries.words.size, it, emojiRecommendIndex)
            }
        }
        // Shortcuts, decoded sentences and auxiliary words can enter after engine filtering.
        if (!englishMode && !doublePinyin && !t9EnglishActive() && localEmpty)
            entries.removeSpills(panelPreedit)
        entries.removeHidden()
        if (panelPreedit.length >= 6 && !englishMode && !t9EnglishActive() && localEmpty &&
            !emailShown && !preeditHadCommittedPart && arithmeticOffer == null &&
            !paging.deepActive && paging.stripPage == 0 && !passwordFieldNow()
        ) {
            entries.replace(StripPromotion.repeatBackups(panelPreedit, entries.words, entries.ids))
        }
        return arithmeticOffer != null
    }

    private fun renderRankedCandidates() {
        forgetPendingWord()
        if (!preeditComponent.awaitingTypedKeys) clearPreviewCheck()
        // Partial echoes leave the batch pending until the final event or preview timeout.
        if (!doublePinyin && !englishMode && panelPreedit.isNotEmpty()) {
            queryFrame.flush(panelPreedit, queries.contacts::scheduleContacts, queries::scheduleWordQueries)
        } else queryFrame.reset()
        if (englishMode && !t9EnglishActive()) {
            // This is the current composing text, not next-word prediction.
            // A plain text field can disable suggestions and still show its own keystrokes.
            val type = service.currentInputEditorInfo?.inputType ?: 0
            val permitted = (type and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT &&
                !passwordFieldNow() && service.isInputViewShown
            preeditComponent.showEnglishComposition(if (permitted) service.appliedHostComposition() else null)
        }
        // R1: composition rules live in CandidateMerge so they can be tested without a RecyclerView.
        // 用户开始新的输入时，上一轮的下一词预测立即让位（避免预测词混进新候选）。
        // 清单 G78：候选条只展示每个「同长、只差一字」变体族的第一条，避免近义长句占满条位。
        // 展开窗直接读 NineKeyLocalCandidates.expandedTexts()，不受这里影响，仍能看到全部。
        val (local, localShortcuts) = visibleLocalWords()
        // m02287: the strip must render the same layered order as the expanded window.
        // Without this the bar kept the raw engine order (hangzhou -> 含 first) even when the
        // ranker had already scored 杭州 higher for the dropdown.
        // Both ranking passes must see this frame's code. A previous prefix can
        // otherwise be scored as a whole word and then frozen by the stability pass.
        lastCode = NineKeyLocalCandidates.placeholder()
            ?: panelPreedit.takeIf {
                it.isNotEmpty() && NineKeyLocalCandidates.preedit() == null &&
                    !NineKeyLocalCandidates.hasLocalChips()
            } ?: service.currentPreeditCode
        val frame = ranking.Frame()
        val (layeredTexts, layeredIndices) = ranking.layerCandidates(engineTexts, engineIndices, frame)
        // If the layer pass reordered the engine candidates, its order is already the final one
        // (single-syllable bias, remaining-code filter, emoji slot); running the legacy ranker a
        // second time would undo it. Only fall back to it when layering changed nothing.
        val layeredChanged = layeredTexts.size != engineTexts.size ||
            layeredTexts.indices.any { layeredTexts[it] != engineTexts[it] }
        // U1：候选条合成前的最后一步做归一化去重（全/半角、大小写、繁简、零宽），只删重复项，
        // 不重排。`layeredTexts` 与 `layeredIndices` 是并行数组，必须成对删除，否则点击候选
        // 会拿到别的词的引擎索引。
        val (stripTexts, stripIndices) = CandidateNormalizer.dedupeIndexed(layeredTexts, layeredIndices)
        val rawMerged = CandidateMerge.merge(
            local,
            // G82: 完整列表由 [stripPage] 切片后再交给 adapter，不能先按容量截断——否则第 2
            // 页永远是空的。引擎一帧最多 16 条，全量合并没有性能风险。
            stripTexts,
            stripIndices,
            engineTotal
        )
        // Item 1: drop the word that just reached the editor from this one stale frame only.
        val committedWord = CommittedCandidateFilter.consume()
        val merged = if (committedWord == null) rawMerged else {
            val keep = rawMerged.texts.indices.filter { rawMerged.texts[it] != committedWord }
            val dropped = rawMerged.texts.size - keep.size
            MergedCandidates(
                Array(keep.size) { rawMerged.texts[keep[it]] },
                IntArray(keep.size) { rawMerged.nativeIndices[keep[it]] },
                (rawMerged.total - dropped).coerceAtLeast(keep.size)
            )
        }
        // Items 33/36: while the nine-key run has no word yet the strip keeps one chip built from
        // the live pinyin preedit ("ni|hao"), else from the raw digit run, and never goes blank.
        // It carries PLACEHOLDER_INDEX so a tap stays a no-op and cannot intercept input.
        val placeholder = if (merged.texts.isEmpty()) {
            CandidateSyllableText.placeholder(
                NineKeyLocalCandidates.preedit(),
                NineKeyLocalCandidates.placeholder()
            ) ?: CandidateSyllableText.placeholder(
                // m02074: 26 键只剩「剩余拼音」时才显示占位；已上屏部分不再出现在候选条上。
                panelPreedit.takeIf {
                    it.isNotEmpty() &&
                        NineKeyLocalCandidates.preedit() == null &&
                        !NineKeyLocalCandidates.hasLocalChips()
                },
                null
            ) ?: CandidateSyllableText.ELLIPSIS.takeIf { engineTotal > 0 }
        } else null
        // R1: remember the code this strip belongs to, then lift candidates this user already
        // picked for the same code. Placeholder chips never participate.
        if (placeholder != null) lastCode = ""
        val favorites by lazy(LazyThreadSafetyMode.NONE) { frame.lookups.favorites(lastCode, pinnedCandidates) }
        fun isFavorite(word: String) = word in favorites
        // Local candidates already include learning, pinned order and exact digit spans.
        // Ranking them again against the editor's previous code can displace the correct result.
        val ranked = if (local.isEmpty() && !layeredChanged && placeholder == null && lastCode.isNotEmpty() && merged.texts.size > 1)
            queries.rankCandidates(merged.texts, merged.nativeIndices, lastCode) else null
        val texts = when {
            merged.texts.isEmpty() && placeholder != null -> arrayOf(placeholder)
            ranked != null -> ranked.first
            else -> merged.texts
        }
        val nativeIndices = when {
            merged.texts.isEmpty() && placeholder != null ->
                intArrayOf(NineKeyLocalCandidates.PLACEHOLDER_INDEX)
            ranked != null -> ranked.second
            else -> merged.nativeIndices
        }
        val baseTotal = if (merged.texts.isEmpty() && placeholder != null) 1 else merged.total
        // 二.1：引擎候选出来后按上下文做一次稳定重排（同分保序）；九键本地词与英文 t9 不参与。
        val (orderedTexts, orderedIndices) =
            if (placeholder == null && !t9EnglishActive()) queries.orderByContext(texts, nativeIndices)
            else texts to nativeIndices
        // 九键英文模式：优先展示 t9-en 的英文候选，不再混排中文引擎候选（互斥）。
        val baseTexts = if (t9EnglishActive()) emptyArray() else orderedTexts
        val baseIndices = if (t9EnglishActive()) IntArray(0) else orderedIndices
        // The keyboard already resolved this full syllable. Do not pin a smiley from
        // another reading of the same digits ahead of the character choices.
        val exactNine = local.isNotEmpty() && NineKeyLocalCandidates.preedit()?.let { reading ->
            reading.length >= 2 && reading.all { it in 'a'..'z' } &&
                !SingleSyllableChars.exactCharactersIfReady(reading).isNullOrEmpty()
        } == true
        val (enhancedTexts, enhancedIndices) = ranking.enhanceWithAux(
            baseTexts,
            baseIndices,
            frame,
            allowEmoji = !exactNine && placeholder == null && !t9EnglishActive() &&
                (panelPreedit.length != 1 || (!englishMode && local.isEmpty() &&
                    EmojiSuggestions.forInput(panelPreedit, null) != null)) &&
                InputToolPreferences.emojiRecommendEnabled(context),
            preedit = lastCode,
            nineKeyDigits = NineKeyLocalCandidates.code().takeIf {
                NineKeyLocalCandidates.preedit() != null
            }
        )
        // m03074 3: one stable post-pass owns the emoji rule (laugh face in slot 2, a single
        // picker entry at the tail, no other emoji). Everything below — total, adapter, snapshot,
        // session, group decoration — reads the pinned arrays, so the strip and the dropdown
        // cannot disagree.
        val (pinnedTexts, pinnedIndices) = if (exactNine) enhancedTexts to enhancedIndices
            else EmojiSlot.pin(enhancedTexts, enhancedIndices,
                promote = local.isEmpty() || NineKeyLocalCandidates.code()?.length != 2 ||
                    enhancedTexts.firstOrNull() in setOf("笑死", "笑哭", "思考", "哈哈", "开心"),
                semantic = enhancedIndices.indexOf(emojiAuxIndex).takeIf { it >= 0 }?.let { enhancedTexts[it] }
            )
        // m03782: minimal exact-code phrase chip promotion. Only one already-in-table phrase is
        // moved/prepended; no ranker pass, no full-table sort — the rest of the strip keeps its
        // engine/aux order. This avoids the main-thread cost that got the smartReorder experiment
        // rolled back.
        val userShortcuts = org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.current
        val userFirst = when {
            t9EnglishActive() || englishMode || placeholder != null -> null
            local.isNotEmpty() -> userShortcuts.matches(NineKeyLocalCandidates.code().orEmpty(), emptySet(), null)
                .firstOrNull { it.order == 1 && it.value == local.first() }?.value
            else -> userShortcuts.first(ranking.phraseCode())
        }?.takeIf { !HiddenCandidates.isHidden(it) && it in pinnedTexts }
        val pinnedCode = if (local.isNotEmpty()) NineKeyLocalCandidates.code().orEmpty() else lastCode
        val explicitPin = if (t9EnglishActive() || englishMode || placeholder != null) null
            else frame.lookups.pins(pinnedCode).firstOrNull {
                it in pinnedTexts && !HiddenCandidates.isHidden(it)
            }
        val promotedPhrase = userFirst ?: explicitPin ?: if (
            local.isEmpty() && queries.preferPhraseEnabled() && !t9EnglishActive() && lastCode.isNotEmpty()
        ) {
            runCatching { CommonPhrases.lookup(lastCode).firstOrNull() }.getOrNull()
        } else null
        val (displayTexts, displayIndices) = ExactPhrasePromotion.promote(
            pinnedTexts,
            pinnedIndices,
            promotedPhrase,
            PHRASE_INDEX_BASE,
        )
        // 26 键：拼音已全部上屏、候选条为空时，用 bigram 下一词预测填满（点击走 commitAuxiliary）。
        // `@` 刚上屏（preedit 已空）、引擎没有候选时，把邮箱后缀当成这一条的内容，
        // 否则 updateCandidates 会判定「没内容」把整条 strip 收起（用户看到的就是按 @ 没反应）。
        // 占位 chip（省略号）不算内容：@ 之后引擎没候选时 placeholder 可能是 ELLIPSIS，
        // 这时仍然要显示邮箱后缀，所以这里既要求 preedit 为空，又只把「真实候选」当内容。
        // 常驻 😊 入口不是「真实候选」：它每个 preedit 都挂在候选条末尾，若把它算作内容，
        // @ 上屏后的 emailChips 永远不会显示（v0.5.8「@ 只出 😊」的根因）。
        val emailChips = emailSuggestions(displayIndices)
        val emailShown = emailChips.isNotEmpty()
        val emailPageSize = prepareEmailPage(emailChips)
        val entries = if (emailShown) {
            val chips = EmailChipPaging.slice(emailChips, emailPageSize, paging.emailPage)
            StripEntries(chips.toTypedArray(), StripPublication.emailIndices(chips.size, paging.emailPage * emailPageSize))
        } else StripEntries(displayTexts, displayIndices)
        // 26 键整词简拼（kfzjsw → 孔夫子旧书网）：引擎也可能凑出同一串，但常被更长的
        // 错误切分挤到后面。此时把简拼命中提到首位，用户至少能第一眼看到它。
        val promotedAbbrev = if (
            !t9EnglishActive() && panelPreedit.length >= 5 &&
            panelPreedit.all { it in 'a'..'z' }
        ) {
            queries.abbrevHits.firstOrNull { it in entries.words }
        } else {
            null
        }
        if (promotedAbbrev != null && entries.words.isNotEmpty() && entries.words[0] != promotedAbbrev) {
            entries.promote(entries.words.indexOf(promotedAbbrev), 0)
        }
        // v0.5.8：文本里没有任何可见字符的候选（空串、纯空格、零宽连接符、孤立组合符）会在
        // 候选条上画成一枚「几乎空白」的 chip，还把真正的首候选顶到第二位。这里统一剔除，
        // texts/indices 同步裁剪，点击仍然提交用户看到的那一枚。邮箱后缀行有分页/总数口径，
        // 不参与（后缀常量本身都可见）。
        if (!emailShown) entries.replace(CandidateChipText.dropInvisible(entries.words, entries.ids))
        if (!emailShown && !englishMode && !t9EnglishActive() && !preeditHadCommittedPart &&
            LatinCandidates.safeComposition(latinRawPreedit, panelPreedit, service.appliedHostComposition(), latinPanelVisible())
        ) {
            entries.replace(LatinCandidates.promoteDictionaryBacked(
                entries.words, entries.ids, ranking.latinDictionaryBacked
            ))
        }
        var trustedHead: String? = null
        var mixedTail: String? = null
        var mixedWord: String? = null
        var mixedReading: String? = null
        var mixedPenultimate: String? = null
        var wholePhrase: String? = null
        var matchingInitials: List<String> = emptyList()
        var priorityPair: Pair<String, String>? = null
        var priorityTicket = 0
        var swappedHead: String? = null
        var fullBackup: String? = null
        var verified: List<String> = emptyList()
        var packedReadings: List<String> = emptyList()
        if (!doublePinyin && !englishMode && !emailShown && !preeditHadCommittedPart && !t9EnglishActive() &&
            placeholder == null && !PasswordFieldPolicy.isPassword(service.currentInputEditorInfo)
        ) {
            val code = ranking.phraseCode().replace("'", "").replace(" ", "")
            if (code.length >= 2) {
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
                    mixedTail != null -> listOf(mixedTail)
                    completion != null -> listOf(completion.word)
                    canComplete && code.length >= 7 -> readings.sharedEndings(code).filterNot { HiddenCandidates.isHidden(it) }
                    else -> emptyList()
                }
                val matches = if (suggestions.isNotEmpty()) baseReadings.copy(
                    abbreviated = (suggestions + baseReadings.abbreviated).distinct().take(10)
                ) else baseReadings.withInitial(app?.takeIf { it in baseReadings.abbreviated }).let { hits ->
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
                            ::isFavorite, { RemainderCandidateFilter.pinyinOf(it) }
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
        }
        val arithmeticActive = appendToolsAndFilter(entries, emailShown, local.isEmpty())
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
            entries.replace(org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.place(
                entries.words, entries.ids, personal, if (localShortcuts.isEmpty()) PERSONAL_INDEX_BASE else null
            ))
        }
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
        if (panelPreedit.isNotEmpty() && !englishMode && !t9EnglishActive() && local.isEmpty() &&
            NineKeyLocalCandidates.preedit() == null && !preeditHadCommittedPart && !emailShown &&
            personal.isEmpty() && explicitPin == null && userFirst == null &&
            placeholder == null && !passwordFieldNow() && paging.stripPage == 0 && !paging.deepActive) {
            entries.detach()
            val visible = if (layoutManager.findFirstVisibleItemPosition() == 0)
                layoutManager.findLastCompletelyVisibleItemPosition() + 1 else 0
            stableStrip.apply(panelPreedit, engineBaseTexts, entries.words, entries.ids, visible, trustedHead)
            ReadingPresentation.preferMatchingPrefixes(
                panelPreedit, entries.words, entries.ids, RemainderCandidateFilter::pinyinOf, ::isFavorite,
                generatedIndices, verified
            )
            fullBackup?.let { ReadingPresentation.reserveBackup(it, entries.words, entries.ids, ::isFavorite) }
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
        val trackSegment = !englishMode && !emailShown && !t9EnglishActive() && !passwordFieldNow() &&
            NineKeyLocalCandidates.preedit() == null && panelPreedit.isNotBlank()
        if (!trackSegment) continuation.clear()
        else if (preeditHadCommittedPart && entries.words.isNotEmpty() && !isFavorite(entries.words[0])) {
            val pos = continuation.match(panelPreedit, entries.words, entries.ids)
            if (pos > 0) entries.promote(pos, 0)
        }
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
            ReadingPresentation.deferOverlongGuess(panelPreedit, entries.words, entries.ids, ::isFavorite,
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
        val literalInput = trackSegment && !preeditHadCommittedPart && placeholder == null
        val whole = literalInput && SingleSyllableChars.preferLiteralReading(panelPreedit)
        // Shared eligibility keeps partial selections, user choices and deep pages
        // out of the automatic full-reading passes.
        val canCheckSegments = trackSegment && placeholder == null && local.isEmpty() && !paging.deepActive &&
            personal.isEmpty() && userFirst == null && explicitPin == null
        val rankLiteral = canCheckSegments && !preeditHadCommittedPart && !whole
        val rankFirstPage = rankLiteral && paging.stripPage == 0
        val firstReading = if (whole) panelPreedit else if (literalInput && verified.isNotEmpty())
            org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
                .readingOf(verified.first(), panelPreedit)?.substringBefore(' ') else null
        if (firstReading != null) {
            val literal = ReadingPresentation.literalSyllable(panelPreedit, entries.words, entries.ids, verified,
                SingleSyllableChars.exactCharactersIfReady(firstReading).orEmpty(), whole,
                { word, ticket ->
                    word == explicitPin || isFavorite(word) || personal.any { it.value == word } ||
                        ranking.auxChipTypes[ticket] == CandidateChipType.CONTACT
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
                ranking.auxChipTypes[ticket] != CandidateChipType.CONTACT &&
                entries.words.first() != trustedHead && !isFavorite(entries.words.first())) {
                entries.replace(FullSpellingOrder.apply(panelPreedit, entries.words, entries.ids, verified,
                    frame.lookups::words, HiddenCandidates::isHidden))
            }
        }
        // Recheck after stable prefix restoration, even when the exact leader is already correct.
        val quality = if (rankLiteral || (canCheckSegments && panelPreedit.length in 3..48 &&
                (preeditHadCommittedPart || entries.words.firstOrNull()?.length == 3) && entries.words.size > 2)) {
            StripReadingQuality(panelPreedit, verified, favorites, ranking.auxChipTypes, frame.full).also {
                it.rank(entries, rankLiteral, rankFirstPage, preeditHadCommittedPart,
                    publication.code, queries::sentenceScores)
                if (rankLiteral) it.checkBackups(entries, mixedTail, mixedWord, mixedReading, mixedPenultimate)
            }
        } else null
        qualityCode = panelPreedit
        gridQuality = quality?.reject
        gridDefer = quality?.defer
        var segmentWeak = quality?.weakSegment

        // Only request corrections when eligible. Passing false also cancels an older query.
        fun newCorrections() = StripCorrections(panelPreedit, verified, favorites, ranking.auxChipTypes,
            frame.full, frame.lookups, promotedPhrase).also { it.defer = gridDefer }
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
        var questionActive = corrections?.active == true
        if (corrections != null) gridDefer = corrections.defer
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
                val earlier = gridDefer
                gridDefer = { word -> word == echo || earlier?.invoke(word) == true }
                qualityCode = panelPreedit
            }
        }
        // A two-key syllable must not be interpreted as two initials by the
        // full-pinyin correction layer. Keep native click indices with the words.
        if (doublePinyin && panelPreedit.isNotEmpty() && !emailShown && !arithmeticActive) {
            entries.replace(DoublePinyinStrip.nativeChoices(engineTexts, engineIndices, committedWord))
            gridDefer = null
            qualityCode = ""
            segmentWeak = null
        }
        // Resolve the visible backups once after segment, context and question reranking.
        if (rankFirstPage && !doublePinyin && !questionActive) {
            if (entries.words.isNotEmpty() && (entries.words[0] in verified || entries.ids[0] in generatedIndices) &&
                panelPreedit.length in 5..40 && panelPreedit.all { it in 'a'..'z' }) {
                val confirmed = verified + packedReadings
                entries.detach()
                ReadingPresentation.preferUsableBackups(entries.words, entries.ids, confirmed, generatedIndices,
                    ::isFavorite) { word ->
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
                else -> ExactPhrasePromotion.neighborParticle(panelPreedit)?.takeIf { CorrectionPolicy.read(context).near }
            }
            if (alternative != null && !HiddenCandidates.isHidden(alternative) && entries.words.isNotEmpty()) {
                entries.replace(ExactPhrasePromotion.placeAlternative(entries.words, entries.ids, alternative) { word, id ->
                    isFavorite(word) || id in learnedIndices || ranking.auxChipTypes[id] == CandidateChipType.CONTACT
                })
            }
            val page = FullSpellingOrder.finish(panelPreedit, entries.words, entries.ids, verified, packedReadings,
                { word, id -> isFavorite(word) || ranking.auxChipTypes[id] == CandidateChipType.CONTACT },
                RemainderCandidateFilter::pinyinOf)
            if (page.deferred.isNotEmpty()) {
                val prior = gridDefer
                val deferred = page.deferred
                gridDefer = { it in deferred || prior?.invoke(it) == true }
                qualityCode = panelPreedit
            }
            entries.replace(page.words, page.ids)
            val pair = priorityPair
            if (pair != null && entries.words.firstOrNull() == pair.first &&
                !HiddenCandidates.isHidden(pair.second) && isCommonIndex(priorityTicket)) {
                if (pair.second !in entries.words) entries.insert(entries.words.size, pair.second, priorityTicket)
                ReadingPresentation.reserveBackup(pair.second, entries.words, entries.ids, ::isFavorite)
            }
        }
        // Only propose the alternate when no exact phrase or reserved slot owns this row.
        if (rankFirstPage && !doublePinyin && frame.primaryPath != null && frame.full != null &&
            verified.isEmpty() && packedReadings.isEmpty() && priorityPair == null &&
            personal.isEmpty() && userFirst == null && explicitPin == null && entries.words.size >= 2 &&
            (0..1).none { i -> isFavorite(entries.words[i]) || entries.ids[i] in learnedIndices ||
                ranking.auxChipTypes[entries.ids[i]] == CandidateChipType.CONTACT }) {
            val alternative = PhraseAlternative.lookup(requireNotNull(frame.primaryPath), entries.words[0], frame.full)
            if (alternative != null && !HiddenCandidates.isHidden(alternative)) {
                val at = entries.words.indexOf(alternative)
                if (at == -1) entries.insert(1, alternative, PHRASE_ALTERNATIVE_INDEX)
                else if (at > 1) entries.promote(at, 1)
            }
        }
        // Restore user slots last, with live engine indices from this revision.
        val reserved = corrections?.reserve(entries, gridDefer) == true
        if (reserved) {
            if (placeholder != null) lastCode = panelPreedit
            questionActive = true
            gridDefer = corrections?.defer
        }
        if (rankLiteral && !doublePinyin && !arithmeticActive &&
            panelPreedit.endsWith("ma") && (corrections != null || queries.sentenceDecodeEnabled())) {
            if (corrections == null) corrections = newCorrections()
            if (corrections.offerPlace(entries, gridDefer) {
                    org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon.knownPlace(it)
                }) {
                questionActive = true
                gridDefer = corrections.defer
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
                !HiddenCandidates.isHidden(it) && entries.words.firstOrNull()?.let(::isFavorite) != true }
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
            entries.dedupeMixedScript(::candidateText)
        }
        val finalTexts = entries.words
        stableStrip.displayed(panelPreedit, finalTexts)
        if (trackSegment && !preeditHadCommittedPart)
            continuation.update(panelPreedit, "", finalTexts.firstOrNull())
        val total = when {
            t9EnglishActive() -> finalTexts.size
            emailShown -> max(baseTotal, emailChips.size)
            else -> max(baseTotal, finalTexts.size)
        }
        lastRenderTotal = total
        // G82：折叠态候选条的完整长度。页码必须按「真正能翻过来的条数」算，而不是展开窗的
        // 137 深扫 total，否则会出现 1/23 但列表只有 8 条的空页。
        paging.stripPageItems = if (emailShown) emailChips.size else finalTexts.size
        // Item 44: counts only, no candidate text.
        CandidateSourceStats.record(local.size, engineTexts.size, pinnedCandidates.size)
        configureChipWidths(emailShown)
        val page = visiblePage(
            entries, if (emailShown) emailPageSize else null,
            engineTotal.coerceAtLeast(engineTexts.size).coerceAtLeast(local.size),
            segmentWeak, reserved, verified, ::isFavorite,
            canFocus = slots == null && !questionActive && singleInitial == null &&
                personal.isEmpty() && local.isEmpty()
        )
        // Adaptive spelling chips also set questionActive. They must not bypass
        // backup checks when the original full reading still owns the first slot.
        if (literalInput && !doublePinyin && !paging.deepActive && paging.stripPage == 0 &&
            page.words.size >= 3 && (page.words.first() in verified || page.words.first() == swappedHead)) {
            val full = frame.full
            val keep = org.fcitx.fcitx5.android.input.candidates.BackupPriority.compoundSlots(
                panelPreedit.replace("'", "").replace(" ", ""), page.words, verified,
                { i ->
                    val id = page.ids[i]
                    (reserved && id in (ADAPTIVE_INDEX_BASE - 1)..ADAPTIVE_INDEX_BASE) ||
                        id == MATH_SYMBOL_INDEX || id == MATH_NAME_INDEX || id in learnedIndices ||
                        id <= PERSONAL_INDEX_BASE || id in (QUESTION_INDEX_BASE - 1)..QUESTION_INDEX_BASE ||
                        ranking.auxChipTypes[id] == CandidateChipType.CONTACT || page.words[i] == userFirst ||
                        page.words[i] == explicitPin || page.words[i] == slots?.first ||
                        page.words[i] == slots?.visible || isFavorite(page.words[i])
                },
                { w -> full?.pinyinOf(w) ?: RemainderCandidateFilter.pinyinOf(w) },
                { w -> full?.pinyinOf(w) != null || org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.has(w) ||
                    org.fcitx.fcitx5.android.input.candidates.CandidateQuality.supported(w) },
                repairedInitial = page.words.first() == swappedHead)
            if (keep != null) page.select(keep)
        }
        if (rankFirstPage && !doublePinyin && page.words.size == 1 && page.words[0] in verified) {
            val stem = org.fcitx.fcitx5.android.input.candidates.BackupPriority.stemTicket(
                page.words[0], engineBaseTexts, engineBaseIndices, HiddenCandidates::isHidden)
            if (stem != null) page.insert(page.words.size, engineBaseTexts[stem], engineBaseIndices[stem])
        }
        bindPublishedPage(entries, page, total, emailChips, local.size, promotedAbbrev != null)
    }

    private fun visiblePage(
        entries: StripEntries, emailPage: Int?, available: Int, segmentWeak: ((String) -> Boolean)?,
        reserved: Boolean, verified: List<String>, isFavorite: (String) -> Boolean, canFocus: Boolean
    ): StripEntries {
        val finalTexts = entries.words
        val finalIndices = entries.ids
        val emailShown = emailPage != null
        // G79：指示器的分母必须与这一帧真正交给 adapter 的分页口径一致。邮箱后缀行有自己的
        // 每页条数（56dp），其余行用上面的引擎/本地容量。
        val defaultCapacity = if (emailPage != null) {
            emailPage.coerceAtLeast(1)
        } else {
            CandidateChipBudget.visibleCount(
                view.width, context.resources.displayMetrics.density,
                finalTexts.firstOrNull().orEmpty(), finalTexts.size,
                available
            )
        }
        // G82：容量变化（旋转/分屏/字号）后旧页码会指向不存在的区间，回到第一页。候选变少时
        // 也夹回最后一页，避免点过一次分页器后候选条变空白。
        val stripCapacity = segmentWeak?.let { weak ->
            org.fcitx.fcitx5.android.input.candidates.BackupPriority.segmentCapacity(
                defaultCapacity, finalTexts.size
            ) { i ->
                val id = finalIndices[i]
                !(reserved && id in (ADAPTIVE_INDEX_BASE - 1)..ADAPTIVE_INDEX_BASE) &&
                    (id >= 0 || id in nativeAlternativeIndices || isCommonIndex(id)) &&
                    ranking.auxChipTypes[id] != CandidateChipType.CONTACT && weak(finalTexts[i])
            }
        } ?: defaultCapacity
        val stripRange = paging.preparePage(stripCapacity)
        return if (emailShown) {
            StripEntries(finalTexts, finalIndices)
        } else if (paging.deepActive) {
            StripPublication.slice(paging.deepTexts, paging.deepIndices, stripRange)
        } else {
            val presentation = queries.nativeSentenceAlternatives
            val focus = if (canFocus && paging.stripPage == 0 && !englishMode && !preeditHadCommittedPart &&
                NineKeyLocalCandidates.preedit() == null &&
                presentation.anchor.isNotEmpty()
            ) {
                presentation.focusedFirstPage(
                    finalTexts.asList(),
                    finalTexts.indices.asSequence().filter { finalIndices[it] >= 0 }.map { finalTexts[it] },
                )
            } else null
            if (focus == null) StripPublication.slice(finalTexts, finalIndices, stripRange)
            else {
                val prefix = presentation.verifiedPrefix?.takeIf {
                    !HiddenCandidates.isHidden(it.text) && service.canCommitVerifiedSentencePrefix(it)
                }
                StripPublication.focusedPage(finalTexts, finalIndices, stripRange, focus, verified,
                    presentation.anchor, prefix?.text, isFavorite)
            }
        }
    }

    private fun configureChipWidths(emailShown: Boolean) {
        val maxSpanCount = maxSpanCountPref.getValue().coerceAtLeast(CandidateChipBudget.COMPACT_SPANS)
        when (fillStyle) {
            NeverFillWidth -> {
                layoutMinWidth = 0
                layoutFlexGrow = 0f
            }
            AutoFillWidth -> {
                // v0.5.8：邮箱后缀不按 6 等分设 minWidth。按内容测量再 flexGrow 平分一行，
                // 一页两枚就各占半行，既不会被右缘裁掉，也不会把第 3 枚挤到屏幕外。
                layoutMinWidth = if (emailShown) 0 else {
                    view.width / maxSpanCount - dividerDrawable.intrinsicWidth
                }
                // Grow the chips from the first layout pass. With fewer candidates than
                // span slots each chip is guaranteed to fit, and when the row overflows
                // flexGrow has no positive free space to distribute, so a second layout
                // pass (setting flexGrow after measuring) is unnecessary.
                layoutFlexGrow = 1f
            }
            AlwaysFillWidth -> {
                layoutMinWidth = 0
                layoutFlexGrow = 1f
            }
        }
    }

    /** Publish the complete list and its visible slice together, before issuing any new click tickets. */
    private fun bindPublishedPage(
        all: StripEntries, page: StripEntries, total: Int, emailChips: List<String>,
        localSize: Int, resetAnchor: Boolean,
    ) {
        val finalTexts = all.words
        val finalIndices = all.ids
        val emailShown = emailChips.isNotEmpty()
        // U4: equal-slot auto-fill is exactly what squeezed a long first candidate; switch that
        // style to content-aware widths. The email page keeps its fixed 56dp cells.
        val stripPageTexts = page.words
        val stripPageIndices = page.ids
        val hasVerifiedPrefix = VERIFIED_SENTENCE_PREFIX_INDEX in stripPageIndices
        val prefixLayoutChanged = hasVerifiedPrefix != (VERIFIED_SENTENCE_PREFIX_INDEX in adapter.nativeIndices)
        if (hasVerifiedPrefix) {
            // Make room for the optional partial commit at its natural text width.
            layoutMinWidth = 0
            layoutFlexGrow = 0f
        }
        val useHeadWidth = fillStyle == AutoFillWidth && !emailShown && !hasVerifiedPrefix
        val widthModeChanged = adapter.perPositionWidth != useHeadWidth
        adapter.perPositionWidth = useHeadWidth
        val headChanged = adapter.candidates.firstOrNull() != stripPageTexts.firstOrNull()
        // DiffUtil may reuse unchanged rows across engine revisions. Renew their click tickets.
        publication.publish(finalTexts, finalIndices, total, emailChips, localSize,
            NineKeyLocalCandidates.code(), NineKeyLocalCandidates.preedit(), ranking::snapshotLayerOf)
        val renewTickets = publication.renewTickets(candidateRevision)
        adapter.updateCandidates(stripPageTexts, total, stripPageIndices, rebindWidths = prefixLayoutChanged || widthModeChanged || renewTickets)
        // §12 M-33：展开箭头按「翻页总量 vs 当前页条数」判断，和 ◀ ▶ 用同一份数据。
        // 之前用 view.childCount 在 post 里算，RecyclerView 还没挂子项时恒 0，箭头永远不出。
        publishExpandState(maxOf(adapter.total, stripPageTexts.size), stripPageTexts.size)
        // The layout can retain a later candidate as its scroll anchor across adapter diffs.
        // A new composition or a changed head must expose the first candidate again.
        if (publication.anchorAtStart(lastCode, paging.stripPage, !paging.deepActive && !emailShown, headChanged) ||
            resetAnchor) view.scrollToPosition(0)
        bindStripGroups(stripPageTexts, stripPageIndices)
        StripPresentation.announceStrip(view, stripPageTexts)
        // not sure why empty candidates won't trigger `FlexboxLayoutManager#onLayoutCompleted()`
        if (finalTexts.isEmpty()) {
            refreshExpanded(0)
        }
        // Local candidates are published while the keyboard's digit buffer is active; they can be
        // the only chips on the strip, so the bar has to re-evaluate its visibility even when the
        // engine sent no candidate event (e.g. an unrecognized nine-key digit run).
        bar.refreshCandidateStrip()
        // G82：停留信号看的是用户眼前这一页，而不是完整列表的首项。
        noteDwellOnPageChange(stripPageTexts)
    }

    private fun bindStripGroups(stripPageTexts: Array<String>, stripPageIndices: IntArray) {
        // 二.9: segmented chips keep their section order on the strip; give each section its own
        // separator group so the user sees "段1候选 | 段2候选" instead of one flat run.
        val segmentGroups = segmentGroupsByWord()
        groupDecoration.update(IntArray(stripPageTexts.size) { i ->
            val index = stripPageIndices[i]
            // 三.1: typed chips own their separator group (abbrev/spell/format/contact each get
            // one); plain engine/local candidates keep the legacy groupOf rules.
            val type = ranking.chipTypeOf(index, stripPageTexts[i])
            val section = if (index < 0) segmentGroups[stripPageTexts[i]] else null
            when {
                index == emojiAuxIndex -> CandidateGroups.EMOJI
                index == emojiRecommendIndex -> CandidateGroups.EMOJI
                section != null -> SEGMENT_GROUP_BASE + section
                type.group >= 0 -> type.group
                index <= auxIndexBase -> if (t9EnglishActive()) CandidateGroups.ENGLISH else CandidateGroups.ENGINE
                else -> CandidateGroups.groupOf(stripPageTexts[i], index)
            }
        })
    }

    private fun noteDwellOnPageChange(shown: Array<String>) {
        val info = service.currentInputEditorInfo
        if (info == null || !PasswordFieldPolicy.allowsLearning(info) || lastCode.isEmpty()) {
            dwell.clear()
            return
        }
        val top = shown.firstOrNull { word -> word.any { it in '一'..'鿿' } }
        val skipped = dwell.observe(service.inputSessionId, lastCode, CandidatePageState.page.value,
            top, android.os.SystemClock.elapsedRealtime()) ?: return
        runCatching { UserCandidateRanker.get(context).notePassedOver(skipped, lastCode, info.packageName) }
    }

    override fun onCandidateUpdate(data: FcitxEvent.CandidateListEvent.Data) {
        candidateRevision++; dismissCandidateActions()
        paging.resetDeepCandidates()
        paging.deepEvent = data
        paging.deepStart = data.candidates.size
        paging.deepWindow.reset()
        paging.deepForwardOffset = paging.deepStart
        // Words hidden by the user are skipped before display, so the engine index of every
        // remaining candidate is carried alongside the text.
        val visible = HiddenCandidates.visible(data.candidates)
        val pending = paging.pendingEnginePage
        paging.pendingEnginePage = null
        if (pending != null && pending.preedit == panelPreedit &&
            android.os.SystemClock.uptimeMillis() - pending.requestedAt in 0..2000L
        ) {
            paging.stripPage = StripPageSlice.pageAfterEngineUpdate(paging.stripPage, pending.texts, visible.texts)
        }
        engineBaseTexts = visible.texts
        engineBaseIndices = visible.nativeIndices
        engineTotal = data.total
        // Multiple engine events can land before a single display frame. Defer
        // the editor IPC until a scorer actually needs this revision's context.
        queries.contextPreviousText = null
        queries.contextReadPending = PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo)
        // 二.4: the panel event may arrive before the engine reports its (possibly empty) list, so
        // re-evaluate spelling chips against the fresh total instead of the previous composition's.
        if (!doublePinyin && !t9EnglishActive() && panelPreedit.isNotEmpty()) {
            if (!englishMode && panelPreedit.length >= 2 && !preeditHadCommittedPart &&
                NineKeyLocalCandidates.preedit() == null) queryFrame.candidates()
            else queries.scheduleWordQueries(panelPreedit)
        }
        applyPinnedOrder(resetVisible = false)
        scheduleStrip(visible.texts.isNotEmpty() && panelPreedit.isNotEmpty() &&
            !preeditComponent.awaitingSuffix(panelPreedit))
    }

    private var candidateActionMenu: PopupWindow? = null

    /**
     * G64.3: password editors never surface the candidate menu. The flag is refreshed on every
     * input session and re-checked against the live editor info when one is available.
     */
    private var passwordField = false

    private fun passwordFieldNow(): Boolean = passwordField ||
        (service.currentInputEditorInfo?.let {
            org.fcitx.fcitx5.android.input.PasswordFieldPolicy.isPassword(it)
        } == true)

    private fun pinCode(): String {
        if (englishMode || t9EnglishActive() || NineKeyLocalCandidates.isPredictionPage()) return ""
        return PinnedCandidates.normalize(NineKeyLocalCandidates.pinReading() ?: ranking.phraseCode())
    }

    fun showCandidateActionMenu(idx: Int, text: String, ui: CandidateItemUi) {
        if (selection.rewritingSegment()) return
        val root = ui.root
        if (!root.isAttachedToWindow || !root.isShown || root.windowToken == null) return
        if (!CandidateMenuPolicy.reactsToLongPress(text, passwordFieldNow(), CandidateEmoji.isEntry(idx))) return
        val connection = service.currentInputConnection ?: return
        dismissCandidateActions()
        val request = menuRequest
        val session = service.inputSessionId
        val movement = service.directEditGeneration
        val revision = candidateRevision
        val code = pinCode()
        val gate = paging.deepEvent?.let { DeepMenuGate(it, connection, session, movement, revision, paging.deepDisplayOffset, paging.deepPage) }
        val menu = CandidateWordPopup.create(root, theme, code.isNotEmpty()) { pin ->
            if (gate != null && !gate.current(paging.deepEvent, service.currentInputConnection, service.inputSessionId,
                    service.directEditGeneration, candidateRevision, paging.deepDisplayOffset, paging.deepPage)) return@create
            if (request != menuRequest || revision != candidateRevision || session != service.inputSessionId ||
                movement != service.directEditGeneration || connection !== service.currentInputConnection ||
                !service.isInputViewShown || passwordFieldNow() || code != pinCode()) return@create
            stableStrip.reset()
            if (pin) {
                PinnedCandidates.pinFirst(context, code, text)
                if (NineKeyLocalCandidates.code() != null)
                    NineKeyLocalCandidates.reorderByPinned(PinnedCandidates.words(context, code))
                applyPinnedOrder()
                service.characterAction(CharacterActionPolicy.Action.SUCCESS)
                requestRender()
            } else {
                PinnedCandidates.forget(context, text)
                selection.forgetLocalCandidate(text)
            }
            view.post { refreshExpanded(view.childCount) }
        }
        candidateActionMenu = menu
        menu.setOnDismissListener { if (candidateActionMenu === menu) candidateActionMenu = null }
        try {
            menu.showAsDropDown(root)
            InputFeedbacks.hapticFeedback(root, longPress = true)
        } catch (e: android.view.WindowManager.BadTokenException) {
            dismissCandidateActions()
        }
    }

    private val localCandidateListener: () -> Unit = {
        requestRender()
    }

    /** 邮箱后缀同样没有引擎事件：`@` 落屏后必须由这条回调触发一次重画。 */
    private val emailChipListener: () -> Unit = { requestRender() }
    private val arithmeticChipListener: () -> Unit = { requestRender() }

    init {
        // Nine-key candidates appear without an engine event, so the strip re-renders when the
        // keyboard publishes or clears them. Keep a strong reference: NineKeyLocalCandidates
        // holds the listener weakly, and an unreferenced lambda would be collected at once.
        NineKeyLocalCandidates.setChangeListener(localCandidateListener)
        EmailDomainSuggestions.setChangeListener(emailChipListener)
        org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions.setChangeListener(arithmeticChipListener)
        // The placeholder chip also embeds the syllable-separated preedit (item 33). It refreshes
        // through the change callback: the keyboard updates the digit placeholder in the same
        // gesture, and PreeditComponent owns the single preedit listener slot.
    }

}
