/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.ports.CandidatePort
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.widget.PopupWindow
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.fcitx.fcitx5.android.data.emoji.RecentEmoji
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.bar.PreeditRemainder
import org.fcitx.fcitx5.android.input.bar.PreeditRemainderTracker
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.LatinCandidates
import org.fcitx.fcitx5.android.input.candidates.CandidateSession
import org.fcitx.fcitx5.android.input.candidates.CandidateSnapshot
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedDedup
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.MainThreadBudget
import org.mechdancer.dependency.manager.must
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

internal interface StripFrameHost : StripPreview.Host, StripCandidateRanking.Host,
    StripPagingController.Host, CandidateSelectionController.Host

class HorizontalCandidateComponent :
    UniqueViewComponent<HorizontalCandidateComponent, RecyclerView>(), InputBroadcastReceiver, CandidatePort {

    private val service by manager.inputMethodService()
    private val context by manager.context()
    private val fcitx by manager.fcitx()
    internal val theme by manager.theme()
    internal val bar: KawaiiBarComponent by manager.must()
    private val preeditComponent: PreeditComponent by manager.must()

    internal val stripHost: StripFrameHost = object : StripFrameHost {
        override val context: Context get() = this@HorizontalCandidateComponent.context
        override val service: FcitxInputMethodService get() = this@HorizontalCandidateComponent.service
        override val preeditComponent: PreeditComponent get() = this@HorizontalCandidateComponent.preeditComponent
        override val enhancementPrefs: android.content.SharedPreferences get() = this@HorizontalCandidateComponent.enhancementPrefs
        override val engineTotal: Int get() = this@HorizontalCandidateComponent.engineTotal
        override val engineBaseTexts: Array<String> get() = this@HorizontalCandidateComponent.engineBaseTexts
        override val panelPreedit: String get() = this@HorizontalCandidateComponent.panelPreedit
        override val englishMode: Boolean get() = this@HorizontalCandidateComponent.englishMode
        override val preeditHadCommittedPart: Boolean get() = this@HorizontalCandidateComponent.preeditHadCommittedPart
        override fun requestRender() = this@HorizontalCandidateComponent.requestRender()
        override fun pendingWordReady() = scheduleStrip(true)
        override fun t9EnglishActive(): Boolean = this@HorizontalCandidateComponent.t9EnglishActive()
        override var lastCode: String
            get() = this@HorizontalCandidateComponent.lastCode
            set(value) { this@HorizontalCandidateComponent.lastCode = value }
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
        override fun passwordFieldNow(): Boolean = this@HorizontalCandidateComponent.passwordFieldNow()
        override val candidateRevision: Long get() = this@HorizontalCandidateComponent.candidateRevision
        override val view: RecyclerView get() = this@HorizontalCandidateComponent.view
        override val fcitx: org.fcitx.fcitx5.android.daemon.FcitxConnection get() = this@HorizontalCandidateComponent.fcitx
        override fun dismissCandidateActions() = this@HorizontalCandidateComponent.dismissCandidateActions()
        override fun candidateText(index: Int, raw: String) =
            this@HorizontalCandidateComponent.candidateText(index, raw)
        override val previewAhead get() = preeditComponent.awaitingSuffix(panelPreedit)
        override val adapter: HorizontalCandidateViewAdapter get() = this@HorizontalCandidateComponent.adapter
        override val windowManager: InputWindowManager get() = this@HorizontalCandidateComponent.windowManager
        override val candidateSession: CandidateSession get() = this@HorizontalCandidateComponent.candidateSession
        override val engineTexts: Array<String> get() = this@HorizontalCandidateComponent.engineTexts
        override val lastSnapshotTexts: Array<String> get() = this@HorizontalCandidateComponent.lastSnapshotTexts
        override val lastSnapshotIndices: IntArray get() = this@HorizontalCandidateComponent.lastSnapshotIndices
        override val contextualUnitOffer: FcitxInputMethodService.ContextualUnitOffer? get() = this@HorizontalCandidateComponent.contextualUnitOffer
        override fun openEmojiPicker() = this@HorizontalCandidateComponent.openEmojiPicker()
        override fun refreshExpanded(count: Int) = this@HorizontalCandidateComponent.refreshExpanded(count)
        override fun saveCommittedSegment(word: String) {
            if (word.any { it in '㐀'..'鿿' }) {
                this@HorizontalCandidateComponent.lastCommittedSegment = word
                this@HorizontalCandidateComponent.lastCommittedCode = preeditRemainder.committedCode
            }
        }
        override fun saveRecentEmoji(items: List<String>) { this@HorizontalCandidateComponent.recentEmoji = items }
        override fun clearOffer() { this@HorizontalCandidateComponent.contextualUnitOffer = null }
        override val doublePinyin: Boolean get() = this@HorizontalCandidateComponent.doublePinyin
        override val pinned: Boolean get() = pinnedCandidates.isNotEmpty()
        override fun scheduleStrip(ready: Boolean) = this@HorizontalCandidateComponent.scheduleStrip(ready)
        override fun publishExpandState(total: Int, count: Int): Unit = this@HorizontalCandidateComponent.publishExpandState(total, count)
    }
    internal val queries: StripCandidateQueries = StripCandidateQueries(stripHost)
    internal val paging: StripPagingController = StripPagingController(stripHost)
    internal val selection: CandidateSelectionController = CandidateSelectionController(stripHost, queries, ::clearEmojiExpiry, paging)
    internal val preview: StripPreview by lazy(LazyThreadSafetyMode.NONE) {
        StripPreview(stripHost, queries, paging, selection, preeditRemainder, queryFrame)
    }
    internal val ranking = StripCandidateRanking(stripHost, queries)

    internal var emojiExpiry: Runnable? = null
    internal fun clearEmojiExpiry() {
        emojiExpiry?.let { view.removeCallbacks(it) }
        emojiExpiry = null
    }

    internal fun onTypingKey(typed: String?, backspace: Boolean = false, erasedUnsent: Boolean = false) =
        preview.onTypingKey(typed, backspace, erasedUnsent)

    internal fun onHostCommit() {
        val clearPreview = preview.showing || adapter.nativeIndices.firstOrNull() == PENDING_WORD_INDEX
        preview.forgetPendingWord()
        preview.clearPreviewCheck()
        preeditComponent.clearPendingKeys()
        if (clearPreview) {
            adapter.updateCandidates(emptyArray(), 0)
            publishExpandState(0, 0)
            bar.refreshCandidateStrip()
        }
        org.fcitx.fcitx5.android.input.candidates.KeyTouchEvidence.clear()
    }

    internal fun handlePinyinSpace(beforeSpace: Long) = preview.handlePinyinSpace(beforeSpace)

    internal fun selectLocalPinyinHead(): Boolean {
        if (panelPreedit.isEmpty()) return false
        if (publication.code != panelPreedit) flushStripForSpace()
        return publication.code == panelPreedit && selection.selectLocalPinyinHead()
    }
    internal fun selectEditedPhrase(phrase: String) = selection.selectEditedPhrase(phrase)
    override fun selectionAction(index: Int, text: String) = selection.selectionAction(index, text)

    // P0-3：停留时长信号（翻页前在同一页停留多久）。
    internal val dwell = CandidateDwell()

    // Coalesce local, engine and geometry changes within a frame.
    internal val touchGate = CandidateTouchGate()
    internal val queryFrame = StripQueryFrame()
    private val drawQueue = StripDrawQueue()

    private fun requestRender() = scheduleStrip(false)

    private fun scheduleStrip(ready: Boolean) {
        if (touchGate.deferRender()) return
        val empty = adapter.itemCount == 0
        val prompt = view.isAttachedToWindow && (
            (ready && (empty || preeditComponent.awaitingTypedKeys ||
                adapter.nativeIndices.firstOrNull() == NineKeyLocalCandidates.PLACEHOLDER_INDEX)) ||
                (empty && (preeditComponent.pendingSpelling.length == 1 ||
                    panelPreedit.length == 1 || NineKeyLocalCandidates.code()?.length == 1))
            )
        val action = drawQueue.request(prompt)
        if (action == StripDrawQueue.Action.KEEP) return
        if (action != StripDrawQueue.Action.UPGRADE) {
            if (BuildConfig.DEBUG) queuedAt = System.nanoTime()
            // Keep the animation callback on upgrade. A traversal barrier can
            // otherwise hold a normal post until after the spelling is drawn.
            view.postOnAnimation(renderFrame)
        }
        if (drawQueue.promptPending) view.post(renderFrame)
    }

    private var queuedAt = 0L
    private val renderFrame = object : Runnable {
        override fun run() {
            // Whichever callback wins reads the latest page. Retire its twin before
            // rendering, since rendering itself can schedule another frame.
            if (drawQueue.promptPending) view.removeCallbacks(this)
            if (!drawQueue.consume()) return
            // DOWN may arrive between posting and running this frame.
            if (touchGate.deferRender()) return
            if (BuildConfig.DEBUG) {
                NineKeyPerf.recordMicros("strip.wait", (System.nanoTime() - queuedAt) / 1_000L)
                NineKeyPerf.timedMicros("strip.render") { renderCandidates() }
                if (!AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()) NineKeyPerf.notePublish()
            } else renderCandidates()
        }
    }

    /** Space may arrive after the new spelling but before the strip's frame callback. */
    internal fun flushStripForSpace() {
        if (!drawQueue.scheduled) return
        if (!drawQueue.promptPending) view.removeCallbacks(renderFrame)
        renderFrame.run()
    }

    // Last engine page, kept so the strip can re-render after a pin reorder without a new
    // engine event.
    // Base order is what the engine sent; engineTexts/engineIndices are the displayed order after
    // item 34's session pin reordering. Keeping both lets unpin restore the original order.
    internal val stableStrip = StableStrip()
    private var engineBaseTexts: Array<String> = emptyArray()
    internal var engineBaseIndices: IntArray = IntArray(0)
        private set
    private var engineTexts: Array<String> = emptyArray()
    internal var engineIndices: IntArray = IntArray(0)
        private set
    private var engineTotal = 0

    internal var lastRenderTotal = 0

    internal val publication = StripPublication()

    private var lastCode: String = ""

    internal val pinnedCandidates = LinkedHashSet<String>()

    // Auxiliary tickets must not overlap nine-key positions.
    private val auxIndexBase = -100_000
    private val emojiAuxIndex = EMOJI_AUX_INDEX

    // Committed-word emoji has its own ticket.
    private val emojiRecommendIndex = -99_997
    private val arithmeticCommittedIndex = -99_996
    private val contextualUnitIndex = -99_995
    internal var contextualUnitOffer: FcitxInputMethodService.ContextualUnitOffer? = null
    private var latinRawPreedit = ""

    private fun latinPanelVisible(): Boolean = LatinCandidates.visiblePanelMatches(
        latinRawPreedit, panelPreedit, preeditComponent.nativeCompositionForCursor,
        preeditComponent.composingTextForMagnifier, preeditHadCommittedPart,
        PreeditLifecycle.enginePreeditVisible(latinRawPreedit)
    )
    private var englishMode = false
    private var doublePinyin = false

    private var panelPreedit = ""

    // After partial commit only the remainder may be ranked.
    private val preeditRemainder = PreeditRemainderTracker()

    // True while the native page only describes a suffix.
    private var preeditHadCommittedPart = false

    // Suppress recomposition of the already committed head.
    internal val continuation = SegmentContinuation()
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

    private var recentEmoji: List<String> = emptyList()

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
        preview.forgetPendingWord()
        preview.clearPreviewCheck()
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
        preview.forgetPendingWord()
        org.fcitx.fcitx5.android.input.candidates.KeyTouchEvidence.clear()
        preview.clearPreviewCheck()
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
        queries.auxiliary.clear()
        clearEnginePage()
        gridFilters.reject = null
        gridFilters.defer = null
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
        val literal = queries.auxiliary.isLiteral(raw)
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
            queries.auxiliary.clear()
        }
        if (!englishMode) {
            queries.englishWords = emptyArray()
            queries.englishPreedit = ""
        } else {
            queries.clearCorrections()
            // Drop stale auxiliary suggestions as well.
            queries.auxiliary.clear()
        }
        requestRender()
    }

    override fun onClientPreeditUpdate(data: FormattedText) {
        // The service and view collect the event independently; render on the next frame.
        if (englishMode || latinRawPreedit.isNotEmpty()) requestRender()
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        // Only the uncommitted tail belongs to the next round of ranking.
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
            queries.auxiliary.clear()
            requestRender()
            return
        }
        queries.englishWords = emptyArray()
        queries.englishPreedit = ""
        if (!englishMode && !preeditHadCommittedPart && NineKeyLocalCandidates.preedit() == null &&
            preeditComponent.awaitingSuffix(newPreedit) && newPreedit.isNotEmpty()) {
            queryFrame.panel(preedit)
            return
        }
        if (englishMode || preedit.length < 2 || preeditHadCommittedPart || NineKeyLocalCandidates.preedit() != null) {
            queryFrame.reset()
            queries.auxiliary.schedule(preedit)
            queries.scheduleWordQueries(panelPreedit)
        } else {
            queryFrame.panel(preedit)
            requestRender()
        }
    }

    // Keep nine-key English out of the full keyboard.
    private fun t9EnglishActive(): Boolean =
        englishMode && NineKeyLocalCandidates.code() != null

    internal fun expandedLetter(): String? = panelPreedit.takeIf {
        !englishMode && !t9EnglishActive() && NineKeyLocalCandidates.preedit() == null &&
            it.length == 1 && it[0] in 'a'..'z'
    }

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

    internal val surface = StripSurface(this)
    val expandedCandidateOffset get() = surface.expandedCandidateOffset
    val adapter get() = surface.adapter
    val layoutManager get() = surface.layoutManager
    override val view: RecyclerView get() = surface.view
    internal fun restoreGridPicker() = surface.restoreGridPicker()
    internal fun placeGridPicker(entry: Pair<String, Int>?) = surface.placeGridPicker(entry)
    internal fun visibleStripTexts() = surface.visibleStripTexts()
    fun resyncExpandedOffset() = surface.resyncExpandedOffset()
    internal fun refreshExpanded(count: Int) = surface.refreshExpanded(count)
    internal fun publishExpandState(total: Int, count: Int) = surface.publishExpandState(total, count)
    private val lastSnapshotTexts get() = publication.frame.texts
    private val lastSnapshotIndices get() = publication.frame.ids
    private val candidateSession get() = publication.session

    internal val gridFilters = StripReadingOrder.GridFilters()
    internal fun deferFor(code: String) = gridFilters.defer?.takeIf { code == gridFilters.code }

    internal fun qualityFor(code: String) = gridFilters.reject?.takeIf { code == gridFilters.code }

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

    // Shared order for the strip and expanded grid.
    internal fun currentRankedTexts(): List<String> = lastSnapshotTexts.toList()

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

    internal val spellPreferences by lazy { context.getSharedPreferences(SpellSuggest.PREFS_NAME, Context.MODE_PRIVATE) }
    internal val spellPreferenceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SpellSuggest.PREF_ENABLED) {
            queries.scheduleWordQueries(panelPreedit)
        }
    }

    /**
     * Single render path: keyboard-local candidates first (negative native index), then the
     * last engine page. Called both by [onCandidateUpdate] and by local-candidate changes.
     */

    internal fun hasPendingWord() = preview.hasPendingWord()

    private fun renderCandidates() {
        val started = System.nanoTime()
        try {
            if (!englishMode && !preeditHadCommittedPart && preeditComponent.awaitingSuffix(panelPreedit)) {
                // Keep a complete, selectable local reading visible even before the engine has a page.
                val visible = preview.showing
                preview.renderPendingSpelling()
                if (visible != hasPendingWord()) bar.refreshCandidateStrip()
            } else renderRankedCandidates()
        } finally {
            MainThreadBudget.record("candidates.render", System.nanoTime() - started)
        }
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
        preview.resolvePrefix(visible.texts, visible.nativeIndices)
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

    internal fun pinCode(): String {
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
