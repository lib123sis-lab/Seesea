/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import org.fcitx.fcitx5.android.input.ports.CandidatePort
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.candidates.horizontal.isCommonIndex
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.transition.Fade
import androidx.transition.Transition
import androidx.lifecycle.lifecycleScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import android.util.DisplayMetrics
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import kotlinx.coroutines.Job
import timber.log.Timber
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesAttached
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesDetached
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidatePageState
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.expanded.FocusedOptions
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyExpandedExtras
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedWordWidth
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedDedup
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedPageState
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedSingleCharFilter
import org.fcitx.fcitx5.android.input.candidates.expanded.PagingCandidateViewAdapter
import org.fcitx.fcitx5.android.input.candidates.expanded.UnboundedCandidatesPagingSource
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.design.MotionSpec
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import kotlin.math.max

abstract class BaseExpandedCandidateWindow<T : BaseExpandedCandidateWindow<T>> :
    InputWindow.SimpleInputWindow<T>(), InputBroadcastReceiver {

    protected val service by manager.inputMethodService()
    protected val theme by manager.theme()
    protected val fcitx by manager.fcitx()
    private val segmentEdit: SegmentRewriteController = SegmentRewriteController(object : SegmentRewriteController.Host {
        override val service: FcitxInputMethodService get() = this@BaseExpandedCandidateWindow.service
        override val adapter: PagingCandidateViewAdapter get() = this@BaseExpandedCandidateWindow.adapter
        override val candidatesSubmitJob: Job? get() = this@BaseExpandedCandidateWindow.candidatesSubmitJob
        override val candidateLayout: ExpandedCandidateLayout get() = this@BaseExpandedCandidateWindow.candidateLayout
        override val attached: Boolean get() = this@BaseExpandedCandidateWindow.attached
        override val horizontalCandidate: HorizontalCandidateComponent get() = this@BaseExpandedCandidateWindow.horizontalCandidate
        override val windowManager: InputWindowManager get() = this@BaseExpandedCandidateWindow.windowManager
        override fun updateEmptyState() = this@BaseExpandedCandidateWindow.updateEmptyState()
        override fun restartPaging(offset: Int, query: String?, shown: Set<String>) = this@BaseExpandedCandidateWindow.restartPaging(offset, query, shown)
    })

    internal val segmentRewriteInFlight get() = segmentEdit.segmentRewriteInFlight
    internal fun deferCollapseDuringRewrite() = segmentEdit.deferCollapseDuringRewrite()
    private fun String.lettersOnly(): String =
        filter { it in 'a'..'z' || it in 'A'..'Z' }.lowercase()

    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private val horizontalCandidate: HorizontalCandidateComponent by manager.must()
    private val selectionPort: CandidatePort get() = horizontalCandidate
    private val windowManager: InputWindowManager by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()

    // Item 104: derive from MotionSpec so the app switch, the system animator scale and power
    // saving all reach the expanded window's scroll animation, not just the app preference.
    protected val disableAnimation: Boolean
        get() = MotionSpec.reduceMotion(context)

    private lateinit var candidateLayout: ExpandedCandidateLayout
    private lateinit var emptyView: TextView

    protected val dividerDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val intrinsicSize = max(1, context.dp(1))
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            theme.bind(paint) { target, palette -> target.color = palette.dividerColor }
        }
    }

    /**
     * Bridge to the keyboard-owned nine-key local candidates.
     *
     * The expanded window only owns a generic candidate grid; the T9 buffer, the local selection
     * entry and the undo bookkeeping live in [org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard].
     * The service wires this controller while the window is attached, so taps and the expanded
     * keyboard's backspace use the same path as the strip instead of the engine's paging actions.
     */
    interface LocalCandidateController {
        /** Commits the tapped local candidate; returns false when it is no longer available. */
        fun selectLocal(text: String): Boolean

        /** Deletes one digit from the local T9 buffer; returns false when nothing was consumed. */
        fun deleteLastDigit(): Boolean
    }

    var localCandidateController: LocalCandidateController? = null

    abstract fun onCreateCandidateLayout(): ExpandedCandidateLayout

    final override fun onCreateView(): View {
        candidateLayout = onCreateCandidateLayout().apply {
            recyclerView.apply {
                // disable item cross-fade animation
                itemAnimator = null
                addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                    if (r - l != oldR - oldL || b - t != oldB - oldT) post {
                        if (attached) {
                            pages.updateMeasuredRows(ExpandedPageState.totalItems())
                        }
                    }
                }
                // Item 160: let D-pad users focus the grid and move between candidates.
                isFocusable = true
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                // Item 40: publish the page the user is looking at so the strip can show "n/N".
                // D: a page is one screen of grid rows, derived from the real column count and
                // row height instead of the engine's 48-candidate paging window.
                addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        val first = (layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                            ?.findFirstVisibleItemPosition()
                            ?: (layoutManager as? FlexboxLayoutManager)?.findFirstVisibleItemPosition()
                            ?: 0
                        // A row can be one cell wide (span 2), so position / columns overestimates
                        // rows. Ask the installed span lookup for the real row index and divide by
                        // the rows a screen holds.
                        val columns = pages.gridColumns.coerceAtLeast(1)
                        val firstRow = (layoutManager as? GridLayoutManager)?.spanSizeLookup
                            ?.getSpanGroupIndex(first.coerceAtLeast(0), columns)
                            ?: if (pages.measuredRowStarts.isEmpty()) first.coerceAtLeast(0) / columns
                            else pages.measuredRowStarts.binarySearch(first.coerceAtLeast(0)).let { if (it >= 0) it else -it - 2 }
                        CandidatePageState.setPage(firstRow / pages.rowsPerPage())
                    }
                })
                // Item 167: the empty label must also react to adapter swaps and page loads.
                addOnChildAttachStateChangeListener(object :
                    RecyclerView.OnChildAttachStateChangeListener {
                    override fun onChildViewAttachedToWindow(view: View) {
                        recyclerView.post { updateEmptyState() }
                    }

                    override fun onChildViewDetachedFromWindow(view: View) {
                        recyclerView.post { updateEmptyState() }
                    }
                })
            }
        }
        installEmptyState()
        return candidateLayout
    }

    /** Item 167: explain the empty grid instead of leaving a blank sheet. */
    private fun installEmptyState() {
        emptyView = TextView(context).apply {
            text = EMPTY_CANDIDATES
            textSize = 14f
            gravity = Gravity.CENTER
            visibility = View.GONE
            theme.bind(this) { view, palette -> view.setTextColor(palette.candidateTextColor) }
        }
        // Center the label over the grid column, not the whole layout: the embedded keyboard
        // strip occupies the trailing 15% and would push a parent-centered label off-center.
        val grid = candidateLayout.recyclerView
        if (grid.id == View.NO_ID) grid.id = View.generateViewId()
        candidateLayout.addView(
            emptyView,
            ConstraintLayout.LayoutParams(
                ConstraintLayout.LayoutParams.WRAP_CONTENT,
                ConstraintLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                startToStart = grid.id
                endToEnd = grid.id
            }
        )
    }

    private fun updateEmptyState() {
        if (!::emptyView.isInitialized) return
        val count = candidateLayout.recyclerView.adapter?.itemCount ?: 0
        emptyView.text = if (singleCharOnly) EMPTY_SINGLE_CHAR_CANDIDATES else EMPTY_CANDIDATES
        emptyView.visibility = if (attached && !segmentEdit.segmentRewriteInFlight && count == 0) View.VISIBLE else View.GONE
    }

    private fun scheduleEmptyStateCheck() {
        candidateLayout.recyclerView.postDelayed({ updateEmptyState() }, 200)
    }

    private val keyActionListener = KeyActionListener { it, source ->
        if (segmentEdit.segmentRewriteInFlight) {
            if (it is KeyAction.LayoutSwitchAction && it.act == ExpandedCandidateLayout.Keyboard.CollapseBtnLabel) {
                segmentEdit.deferCollapseDuringRewrite()
            }
            return@KeyActionListener
        }
        if (it is KeyAction.LayoutSwitchAction) {
            when (it.act) {
                ExpandedCandidateLayout.Keyboard.CollapseBtnLabel -> segmentEdit.collapseToKeyboard()
                ExpandedCandidateLayout.Keyboard.UpBtnLabel -> prevPage()
                ExpandedCandidateLayout.Keyboard.DownBtnLabel -> nextPage()
            }
        } else if (it is KeyAction.SymAction &&
            it.sym.sym == FcitxKeyMapping.FcitxKey_BackSpace &&
            localCandidateController?.deleteLastDigit() == true
        ) {
            // The local T9 buffer consumed the backspace; do not also delete client text.
        } else {
            commonKeyActionListener.listener.onKeyAction(it, source)
        }
    }

    abstract val adapter: PagingCandidateViewAdapter
    abstract val layoutManager: RecyclerView.LayoutManager

    private var offsetJob: Job? = null
    private var remainderJob: Job? = null
    private var lastRealtimeRemainder: String? = null

    /**
     * The pager must snapshot the offset when it is created: [PagingCandidateViewAdapter.offset]
     * changes with every composition, and a pager created once kept paging from the offset of the
     * first composition (usually the end of the engine list), which made the window look blank.
     */
    private fun newPager(
        offset: Int,
        preeditOverride: String? = null,
        shownTexts: Set<String> = emptySet(),
        pinnedTexts: List<String> = emptyList(),
        pinnedIndices: List<Int> = emptyList(),
        chineseComposition: Boolean = !preeditOverride.isNullOrBlank(),
        singleCharOnly: Boolean = this.singleCharOnly,
        focusedChoices: List<String> = emptyList(),
        liveReading: String = if (chineseComposition && preeditOverride == null &&
            segmentEdit.currentLayoutKey() == LAYOUT_26_KEY
        ) segmentEdit.segmentPreedit else "",
    ) = Pager(
        config = PagingConfig(
            pageSize = 48,
            enablePlaceholders = false
        ),
        pagingSourceFactory = {
            val qualityReading = liveReading.ifEmpty {
                preeditOverride.orEmpty().takeIf { chineseComposition && it.length >= 3 &&
                    segmentEdit.currentLayoutKey() == LAYOUT_26_KEY &&
                    it == service.currentPreeditCode.lettersOnly() }.orEmpty()
            }
            val rankLive = qualityReading.isNotEmpty() && !singleCharOnly &&
                segmentEdit.tappedSegment == null && focusedChoices.isEmpty()
            UnboundedCandidatesPagingSource(
                fcitx,
                offset = offset,
                preeditOverride = preeditOverride,
                shownTexts = shownTexts,
                pinnedTexts = pinnedTexts,
                pinnedIndices = pinnedIndices,
                chineseComposition = chineseComposition,
                singleCharOnly = singleCharOnly,
                liveReading = if (rankLive) qualityReading else liveReading,
                rejectComposition = if (rankLive) horizontalCandidate.qualityFor(qualityReading) else null,
                deferComposition = if (rankLive) horizontalCandidate.deferFor(qualityReading) else null,
                focusedChoices = focusedChoices,
                continuation = if (chineseComposition && focusedChoices.isEmpty() &&
                    segmentEdit.tappedSegment == null && segmentEdit.currentLayoutKey() == LAYOUT_26_KEY
                ) horizontalCandidate.remainingChoice() else null,
            )
        }
    )
    private val pages: ExpandedGridPages by lazy {
        ExpandedGridPages(
            { candidateLayout }, { adapter }, { attached }, { preferredColumns },
            { pagedColumns }, ::updatePagedColumns, { bar.refreshCandidateStrip() }
        )
    }

    private var candidatesSubmitJob: Job? = null

    /**
     * M-32：左列底部「单字」只过滤主网格。组合、分段焦点和左列替代音节都不参与过滤，
     * 所以这里只保存网格种类和最近一次的数据描述，切换开关时按同一批数据重建。
     */
    private enum class GridKind { Static, Paged }

    private data class StaticGridSpec(
        val texts: List<String>,
        val indices: List<Int>,
        val onClick: (Int, String) -> Unit,
        val onLongClick: (Int, String, CandidateItemUi) -> Unit,
    )

    private data class PagedGridSpec(
        val offset: Int,
        val preeditOverride: String?,
        val shownTexts: Set<String>,
        val pinnedTexts: List<String>,
        val pinnedIndices: List<Int>,
    )

    private var singleCharOnly = false
    private var gridKind: GridKind? = null
    private var staticGridSpec: StaticGridSpec? = null
    private var pagedGridSpec: PagedGridSpec? = null

    protected open val preferredColumns: Int = CandidateGrid.WORD_UNITS

    protected open val pagedColumns: Int
        get() = (layoutManager as? GridLayoutManager)?.spanCount ?: preferredColumns

    protected open fun updatePagedColumns(columns: Int) {
        (layoutManager as? GridLayoutManager)?.apply {
            if (spanCount != columns) spanCount = columns
        }
    }

    protected val candidateRowHeightPx: Int
        get() = candidateLayout.rowHeightPx

    private fun restartPaging(
        offset: Int,
        preeditOverride: String? = null,
        shownTexts: Set<String> = emptySet(),
        pinnedTexts: List<String> = emptyList(),
        pinnedIndices: List<Int> = emptyList(),
    ) {
        // A reading lookup returns offsets in a different list. While editing a segmented
        // composition only the live engine can decide how many leading syllables a pick consumes.
        val live = segmentEdit.segmentQuery != null && segmentEdit.currentLayoutKey() == LAYOUT_26_KEY
        val query = if (live) null else preeditOverride
        // Automatic segmentation is not a syllable tap. Keep off-screen whole-code
        // suggestions, never native offsets from a different page or partial readings.
        val supplemental = if (live && segmentEdit.tappedSegment == null) {
            val code = service.currentPreeditCode.lettersOnly()
            val frame = horizontalCandidate.snapshot()
            if (code.isNotEmpty() && code == segmentEdit.segmentPreedit && frame.preedit.lettersOnly() == code) {
                frame.items.filter { isCommonIndex(it.index) && it.text !in shownTexts }
                    .sortedByDescending { it.index }.take(14)
            } else emptyList()
        } else emptyList()
        val texts = if (live) supplemental.map { it.text } else pinnedTexts
        val indices = if (live) supplemental.map { it.index } else pinnedIndices
        pagedGridSpec = PagedGridSpec(offset, query, shownTexts, texts, indices)
        gridKind = GridKind.Paged
        candidatesSubmitJob?.cancel()
        pages.startPageObservation()
        val letter = horizontalCandidate.expandedLetter()?.takeIf { segmentEdit.currentLayoutKey() == LAYOUT_26_KEY }
        candidatesSubmitJob = service.lifecycleScope.launch {
            // Rank only on expansion. The six strip slots are not the limit for the grid.
            val extras = if (letter == null) emptyList() else {
                val seen = (shownTexts + texts).toMutableSet()
                org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.charsForPrefix(letter, 120)
                    .filter { seen.add(it) && !HiddenCandidates.isHidden(it) }
            }
            if (!attached || (letter != null && horizontalCandidate.expandedLetter() != letter)) return@launch
            val ids = if (extras.isEmpty()) indices else List(texts.size) { indices.getOrNull(it) ?: -100_000 - it } +
                List(extras.size) { org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedSyllableChars.CHAR_INDEX_BASE - it }
            val focus = segmentEdit.tappedSegment?.takeIf { live }
            val ranges = segmentEdit.segmentController.segments
            val code = service.currentPreeditCode.lettersOnly()
            val range = focus?.let { ranges.getOrNull(it) }
            val ranked = if (focus != null) horizontalCandidate.currentRankedTexts() else emptyList()
            val edits = if (focus != null && focus > 0 && range != null && range.last < code.length) {
                val reading = code.substring(range)
                val syllables = org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
                val chars = syllables.charsForPrefix(reading, FocusedOptions.MAX_EDITS)
                val exact = syllables.exactCharactersIfReady(reading).orEmpty().toSet()
                if (!attached || segmentEdit.tappedSegment != focus || service.currentPreeditCode.lettersOnly() != code) return@launch
                FocusedOptions.edits(ranked, focus, ranges.size, chars, exact,
                    FocusedOptions.MAX_EDITS, HiddenCandidates::isHidden)
            } else emptyList()
            segmentEdit.focusedEdits = edits
            val choices = if (focus != null && edits.isEmpty()) {
                ranked.asSequence().filter { it.length == ranges.size && it.all { ch -> ch in '㐀'..'鿿' } }
                    .map { it.take(focus + 1) }.distinct().take(4).toList()
            } else emptyList()
            val labels = edits.map { it.label }
            val editIds = edits.indices.map { FocusedOptions.FIRST_ID - it }
            newPager(offset, query, shownTexts - labels.toSet(), labels + texts + extras, editIds + ids, focusedChoices = choices,
                chineseComposition = live || letter != null || !query.isNullOrBlank()).flow.collectLatest {
                if (!attached) return@collectLatest
                val resetForReading = query != null && query.length in 2..6 &&
                    !org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.exactCharactersIfReady(query).isNullOrEmpty()
                if (choices.isNotEmpty() || edits.isNotEmpty() || resetForReading) {
                    // RecyclerView retains its previous anchor when Paging inserts the hits.
                    // Wait for the diff so the newly inserted first row is actually visible.
                    launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        adapter.onPagesUpdatedFlow.first()
                        if (attached && (segmentEdit.tappedSegment != null || resetForReading)) pages.scrollToPage(0)
                    }
                }
                adapter.submitData(it)
            }
        }
    }

    /**
     * M-32：静态网格（九键本地词/邮箱后缀）。「单字」开关切换时用同一份未过滤数据重建，
     * 保持点击索引仍指向原始候选身份。
     */
    private fun installStaticGrid(spec: StaticGridSpec) {
        staticGridSpec = spec
        gridKind = GridKind.Static
        val (texts, indices) = if (singleCharOnly) {
            ExpandedSingleCharFilter.apply(spec.texts, spec.indices)
        } else {
            spec.texts to spec.indices
        }
        val columns = preferredColumns
        val manager = candidateLayout.recyclerView.layoutManager
        val spanForText: ((String) -> Int)? = if (manager != null) {
            val measure = ExpandedWordWidth(context)
            fun(text: String) = measure.span(text, manager, columns)
        } else null
        pages.installStripSpanLookup(texts, columns, spanForText)
        candidateLayout.recyclerView.adapter = StripCandidateListAdapter(
            theme,
            texts,
            indices,
            onClick = spec.onClick,
            onLongClick = spec.onLongClick,
            columns = columns,
            rowHeightPx = candidateRowHeightPx,
            spanForText = spanForText,
            candidateText = horizontalCandidate::candidateText,
        )
        pages.itemsPerPage()
        pages.publishGridTotal(texts.size)
    }

    /** M-32：切换「单字」筛选；只重建主网格，不改 preedit/分段焦点/左列。 */
    private fun toggleSingleCharFilter() {
        if (segmentEdit.segmentRewriteInFlight) return
        singleCharOnly = !singleCharOnly
        candidateLayout.setSingleCharFilterActive(singleCharOnly)
        Timber.i("expand single-char filter=%b kind=%s", singleCharOnly, gridKind)
        when (gridKind) {
            GridKind.Static -> staticGridSpec?.let { installStaticGrid(it) }
            GridKind.Paged -> pagedGridSpec?.let { spec ->
                candidateLayout.recyclerView.adapter = adapter
                adapter.refreshWithOffset(spec.offset)
                restartPaging(
                    spec.offset,
                    spec.preeditOverride,
                    spec.shownTexts,
                    spec.pinnedTexts,
                    spec.pinnedIndices,
                )
            }
            null -> Unit
        }
        scheduleEmptyStateCheck()
    }

    /**
     * The offset flow is replayed with the last value. Without this guard, a replay delivered just
     * after [onDetached] can call [InputWindowManager.attachWindow] while the expanded window's
     * view still has the keyboard as parent, crashing with “specified child already has a parent”.
     */
    @Volatile
    private var attached = false

    protected fun scrollPage(edge: Int, forward: Boolean) {
        val count = layoutManager.itemCount
        if (count == 0 || edge == RecyclerView.NO_POSITION) return
        val target = if (forward) edge + 1 else edge - 1
        if (target !in 0 until count) return
        layoutManager.startSmoothScroll(object : LinearSmoothScroller(context) {
            override fun getVerticalSnapPreference() = if (forward) SNAP_TO_START else SNAP_TO_END
            override fun calculateSpeedPerPixel(dm: DisplayMetrics?) =
                if (disableAnimation) Float.MIN_VALUE else super.calculateSpeedPerPixel(dm)
        }.apply { targetPosition = target })
    }

    abstract fun prevPage()

    abstract fun nextPage()

    internal fun onScriptChanged() {
        if (attached) candidateLayout.recyclerView.adapter?.notifyDataSetChanged()
    }

    override fun onAttached() {
        attached = true
        adapter.candidateText = horizontalCandidate::candidateText
        // Measure whole-word spans on both T9 and QWERTY.
        adapter.wordWidth = ExpandedWordWidth(context)
        DebugBus.record(
            DebugBus.Level.INFO,
            "expand.attach",
            "count=${candidateLayout.recyclerView.adapter?.itemCount ?: 0} page=${CandidatePageState.page.value}",
        )
        bar.expandButtonStateMachine.push(ExpandedCandidatesAttached)
        candidateLayout.configureRail(!AppPrefs.getInstance().internal.nineKeyKeyboard.getValue())
        candidateLayout.embeddedKeyboard.also {
            it.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
            it.keyActionListener = keyActionListener
        }
        // L3: a tap on the preedit/split header returns to the side column.
        candidateLayout.onHeaderClick = { segmentEdit.collapseToKeyboard() }
        // M-32: left column's 「单字」 filters the grid only; the composition stays live.
        candidateLayout.onSingleCharFilterClick = { toggleSingleCharFilter() }
        candidateLayout.setSingleCharFilterActive(singleCharOnly)
        offsetJob = service.lifecycleScope.launch {
            var previousCode: String? = null
            var previousOffset: Int? = null
            var previousStrip: List<Pair<String, Int>>? = null
            var previousExact: NineKeyLocalCandidates.ExactReadingExtra? = null
            combine(horizontalCandidate.expandedCandidateOffset, NineKeyLocalCandidates.exactReadingExtra) { offset, exact ->
                offset to exact
            }.collect { (it, exact) ->
                if (!attached) return@collect
                // M-34：改段是指令式的一次重写，中间帧（去字/补字）不得刷新网格或触发收起；
                // 成功/失败都由 applySegmentRewrite 统一收尾。
                if (segmentEdit.segmentRewriteInFlight) return@collect
                Timber.i("expand offset=%d local=%d stripTotal=%d", it, NineKeyLocalCandidates.texts().size, horizontalCandidate.adapter.total)
                // Nine-key: the strip page plus the deep prefix suggestions the strip cannot fit.
                val local = NineKeyLocalCandidates.expandedTexts()
                    .filterNot { text -> HiddenCandidates.isHidden(text) }
                val stripTotal = horizontalCandidate.adapter.total
                val shownTexts = horizontalCandidate.visibleStripTexts()
                // D4-A: the first open must query the remaining code (`shuchu`), not the engine's
                // full run (`候选shuchu`); empty means "no remainder" and the engine path stays.
                // First-open fix: the strip snapshot carries the remainder computed for the
                // frame that produced the visible chips. Reading the live panel preedit here ran
                // one frame behind the commit (host still showed houxuanshuchu), so the dropdown
                // opened with the full-run list and only the second open looked right.
                val snapshotRemainder = horizontalCandidate.snapshot().remainder
                    .takeIf { it.isNotBlank() }
                val remainderPreedit = snapshotRemainder
                    ?: horizontalCandidate.currentRemainderPreedit().takeIf { it.isNotBlank() }
                // v5.1 A3: 26-key expanded window renders the composition as syllable chips.
                segmentEdit.updateSegmentHeader(
                    horizontalCandidate.snapshot().preedit,
                    org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().internal.nineKeyKeyboard.getValue(),
                )
                // Publish the page size the grid actually draws so the strip's paging matches.
                pages.itemsPerPage()
                // Empty-window bug: a replay can carry offset 0 (the strip emitted it while it
                // had no chips), and an offset of 0 was treated as "collapse to the keyboard".
                // The window then closed the instant it opened and looked blank. Only collapse
                // when there is genuinely nothing to show.
                if (it <= 0 && local.isEmpty() && stripTotal <= 0) {
                    runCatching { windowManager.attachWindow(KeyboardWindow) }
                        .onFailure { Timber.w(it, "attach keyboard for empty candidates failed") }
                } else {
                    val offset = it.coerceAtLeast(0)
                    adapter.refreshWithOffset(offset)
                    // A nine-key digit run is owned by the keyboard; the engine page cannot
                    // resolve it, so the expanded window must show the local list whole.
                    // Negative native indices are keyboard-local chips (nine-key word list).
                    // The strip may still hold them while [NineKeyLocalCandidates] has already
                    // been cleared (expand detaches the keyboard), so the snapshot is the reliable
                    // signal that this composition belongs to the nine-key keyboard.
                    val stripHasLocalChips = horizontalCandidate.snapshotIndices().any { it < 0 }
                    // The layout pref is authoritative: after switching to the 26-key keyboard a
                    // previous nine-key session can still leave stale local candidates behind,
                    // and treating those as a nine-key run opened an empty merged grid while the
                    // engine list (stripTotal) was ignored.
                    val nineKeyActive = !horizontalCandidate.emailChipsShown() &&
                        AppPrefs.getInstance().internal.nineKeyKeyboard.getValue() &&
                        (NineKeyLocalCandidates.preedit() != null || local.isNotEmpty() || stripHasLocalChips)
                    // A background nine-key lookup must not restart the 26-key native pager.
                    if (!nineKeyActive && previousOffset == it && previousExact != exact) {
                        previousExact = exact
                        return@collect
                    }
                    // A2/A5: nine-key runs carry keyboard-local words the engine does not know
                    // about. Merge them in front of the engine page instead of choosing one list,
                    // so local and engine candidates are both reachable by continuous scrolling.
                    // D: the window receives one already-sorted list (the merge that feeds it owns
                    // ordering). Re-sorting here made the strip and the dropdown disagree, which is
                    // what duplicated candidates across the two surfaces.
                    val displayLocal = local
                    // m02745: the strip snapshot is the single source of truth. The grid
                    // renders those items first (same order as the bar) and the paged engine
                    // source continues with the remaining engine rows, deduplicated by text.
                    val snapshot = horizontalCandidate.snapshot()
                    // C: a pinyin composition must not put digit literals (`9,898`) or latin
                    // spill (`hangzhou`, `han`) into the grid. Explicit Latin chips retain their
                    // original index, so they remain distinguishable from engine echoes.
                    val gridPairs = ExpandedDedup.dropCompositionNoisePairs(
                        snapshot.items.map { it.text to it.index },
                        composing = remainderPreedit != null,
                    )
                    var surfaceTexts = gridPairs.map { it.first }
                    var surfaceIndices = gridPairs.map { it.second }
                    val currentCode = NineKeyLocalCandidates.code()
                    val originalTexts = surfaceTexts.toHashSet()
                    val exactOnly = if (nineKeyActive && exact?.code == currentCode)
                        exact?.words.orEmpty().filterNot { it in originalTexts }.toHashSet() else emptySet()
                    val exactSession = service.inputSessionId
                    val exactEdit = service.directEditGeneration
                    val exactConnection = service.currentInputConnection
                    fun currentExact(text: String): Boolean = text !in exactOnly ||
                        (exactConnection != null && exactConnection === service.currentInputConnection &&
                            exactSession == service.inputSessionId && exactEdit == service.directEditGeneration &&
                            NineKeyLocalCandidates.code() == currentCode &&
                            NineKeyLocalCandidates.exactReadingExtra.value === exact && !HiddenCandidates.isHidden(text))
                    val keepAnchor = nineKeyActive && currentCode == previousCode && it == previousOffset &&
                        gridPairs == previousStrip && exact != previousExact
                    val grid = candidateLayout.recyclerView
                    val manager = grid.layoutManager as? GridLayoutManager
                    val oldAdapter = grid.adapter as? StripCandidateListAdapter
                    val first = if (keepAnchor) manager?.findFirstVisibleItemPosition() ?: -1 else -1
                    val anchorText = oldAdapter?.cells?.getOrNull(first)?.text
                    val anchorTop = if (first >= 0) manager?.findViewByPosition(first)?.top?.minus(grid.paddingTop) else null
                    // v0.5.8：`@` 后缀不是拼音候选。合成 remainder 非空时，
                    // dropCompositionNoisePairs 会把 qq.com 这类拉丁文本当噪声丢掉，展开窗
                    // 于是只剩「没有更多候选」。邮箱行直接用本次会话的完整 8 个后缀。
                    val emailActive = horizontalCandidate.emailChipsShown()
                    if (emailActive) {
                        surfaceTexts = horizontalCandidate.emailChipsAll()
                        surfaceIndices = horizontalCandidate.emailChipIndices().toList()
                    }
                    if (emailActive) {
                        android.util.Log.i(
                            "EMAILCHIP",
                            "expand email items=${surfaceTexts.size} strip=${snapshot.items.size}" +
                                " total=$stripTotal"
                        )
                    }
                    if (nineKeyActive) {
                        // The strip only publishes one screen of words, so a nine-key dropdown
                        // used to look empty. Extend it with the remaining words of the current
                        // bucket (cheap lookups, ≤2-digit runs) instead of a deep lexicon scan.
                        val extras = nineKeyBucketExtras(surfaceTexts, exact)
                        if (extras.isNotEmpty()) {
                            val base = surfaceTexts.size
                            surfaceTexts = surfaceTexts + extras
                            surfaceIndices = surfaceIndices +
                                List(extras.size) { base + it }.map { -1 - it }
                        }
                    }
                    if (snapshot.items.isEmpty() && stripTotal <= 0) {
                        runCatching { windowManager.attachWindow(KeyboardWindow) }
                            .onFailure { Timber.w(it, "attach keyboard for empty candidates failed") }
                        return@collect
                    }
                    val unseen = ExpandedDedup.dropShownPairs(surfaceTexts.zip(surfaceIndices), shownTexts)
                    val remaining = if (nineKeyActive && !emailActive && currentCode != null &&
                        currentCode.length in 2..3 && exact?.code != currentCode && unseen.size > 12) {
                        val table = NineKeyLexicon.current()?.shortHotwords
                        if (table == null) unseen else NineKeyExpandedExtras.interleaveInitials(
                            unseen, NineKeyExpandedExtras.shortInitials(table, currentCode), originalTexts)
                    } else unseen
                    surfaceTexts = remaining.map { it.first }
                    surfaceIndices = remaining.map { it.second }
                    if (nineKeyActive || emailActive) {
                        // Nine-key words stay keyboard-owned: a static list keeps tap targets
                        // stable (paging cancellation previously left the window empty).
                        // v0.5.8: the same static list is used for the `@` suffix row so all
                        // eight domains are laid out at once instead of paging against an
                        // engine that has no candidates for an empty preedit.
                        installStaticGrid(
                            StaticGridSpec(
                                texts = surfaceTexts,
                                indices = surfaceIndices,
                                onClick = { index, text ->
                                    if (currentExact(text)) {
                                        selectionPort.selectionAction(index, text)()
                                        // Nine-key local commits clear their buffer before dispatch.
                                        // Their engine preedit can already be empty, so no engine
                                        // preedit change will close this grid.
                                        if (nineKeyActive && !currentCode.isNullOrEmpty() && attached &&
                                            NineKeyLocalCandidates.code().isNullOrEmpty() &&
                                            NineKeyLocalCandidates.preedit() == null
                                        ) {
                                            runCatching { windowManager.attachWindow(KeyboardWindow) }
                                                .onFailure { Timber.w(it, "attach keyboard after nine-key commit failed") }
                                        }
                                    }
                                },
                                onLongClick = { index, text, ui ->
                                    if (currentExact(text)) horizontalCandidate.showCandidateActionMenu(index, text, ui)
                                },
                            )
                        )
                    } else {
                        // Start with ranked candidates outside the strip, then fill from the engine.
                        // Filter by text because reordered strip positions are not engine offsets.
                        pages.restorePagedSpanLookup()
                        val visibleSurface = if (singleCharOnly) {
                            ExpandedSingleCharFilter.apply(surfaceTexts, surfaceIndices).first.size
                        } else {
                            surfaceTexts.size
                        }
                        pages.publishGridTotal(visibleSurface)
                        candidateLayout.recyclerView.adapter = adapter
                        adapter.refreshWithOffset(0)
                        restartPaging(
                            0,
                            remainderPreedit,
                            shownTexts,
                            surfaceTexts,
                            surfaceIndices,
                        )
                    }
                    Timber.i(
                        "expand snapshot items=%d stripTotal=%d nineKey=%b remainderLength=%d",
                        snapshot.items.size, stripTotal, nineKeyActive, snapshot.remainder.length,
                    )
                    // scrollToPosition only once the adapter has items: calling it on an empty
                    // adapter leaves a pending scroll position and the next layout pass throws
                    // IndexOutOfBoundsException: Index 0 out of bounds for length 0.
                    val itemCount = candidateLayout.recyclerView.adapter?.itemCount ?: 0
                    if (itemCount > 0) {
                        val nextAdapter = candidateLayout.recyclerView.adapter as? StripCandidateListAdapter
                        val anchorIndex = if (anchorText == null) -1 else nextAdapter?.cells?.indexOfFirst { it.text == anchorText } ?: -1
                        if (keepAnchor && anchorIndex >= 0 && anchorTop != null && manager != null)
                            manager.scrollToPositionWithOffset(anchorIndex, anchorTop)
                        else candidateLayout.resetPosition()
                    }
                    previousCode = if (nineKeyActive) currentCode else null
                    previousOffset = it
                    previousStrip = gridPairs
                    previousExact = exact
                    Timber.i(
                        "expand apply offset=%d local=%d stripTotal=%d nineKeyActive=%b items=%d",
                        offset, local.size, stripTotal, nineKeyActive,
                        candidateLayout.recyclerView.adapter?.itemCount ?: -1
                    )
                    updateEmptyState()
                }
            }
        }
        // m05416: keep the grid on the current remaining code while the user is still typing.
        remainderJob?.cancel()
        lastRealtimeRemainder = horizontalCandidate.snapshot().remainder
        remainderJob = service.lifecycleScope.launch {
            horizontalCandidate.remainderSignal.collect { remainder ->
                if (!attached) return@collect
                // M-34：改段的中间 preedit 会连续改 remainder；冻结到重写结束，避免网格闪回。
                if (segmentEdit.segmentRewriteInFlight) return@collect
                if (remainder == lastRealtimeRemainder) return@collect
                lastRealtimeRemainder = remainder
                // A blank remainder means the composition shrank back to a whole run; the grid must
                // follow that too, otherwise it keeps showing the previous remainder's list.
                reopenWithRemainder(remainder.ifBlank { null })
            }
        }
        scheduleEmptyStateCheck()
    }

    /**
     * m05416: re-query the open grid for a new remainder without closing/reopening it.
     */
    private fun reopenWithRemainder(remainder: String?) {
        val snapshot = horizontalCandidate.snapshot()
        if (snapshot.items.isEmpty()) return
        val composing = remainder?.isNotBlank() == true
        val shownTexts = horizontalCandidate.visibleStripTexts()
        val surfacePairs = ExpandedDedup.dropShownPairs(
            ExpandedDedup.dropCompositionNoisePairs(snapshot.items.map { it.text to it.index }, composing),
            shownTexts,
        )
        val surfaceTexts = surfacePairs.map { it.first }
        val surfaceIndices = surfacePairs.map { it.second }
        Timber.i("expand realtime remainderLength=%d items=%d", remainder.orEmpty().length, surfaceTexts.size)
        pages.publishGridTotal(surfaceTexts.size)
        pages.restorePagedSpanLookup()
        candidateLayout.recyclerView.adapter = adapter
        adapter.refreshWithOffset(0)
        restartPaging(0, remainder?.takeIf { it.isNotBlank() }, shownTexts, surfaceTexts, surfaceIndices)
    }

    fun bindCandidateUiViewHolder(holder: CandidateViewHolder) {
        val index = holder.idx
        val text = holder.text
        val editList = segmentEdit.focusedEdits
        val edit = if (FocusedOptions.isEdit(index)) editList.getOrNull(FocusedOptions.FIRST_ID - index) else null
        val focus = segmentEdit.tappedSegment
        val wholeCode = isCommonIndex(index)
        val originalCode = if (edit != null || wholeCode) service.currentPreeditCode.lettersOnly() else null
        fun staleReading() = wholeCode && (focus != segmentEdit.tappedSegment || originalCode.isNullOrEmpty() ||
            service.currentPreeditCode.lettersOnly() != originalCode ||
            horizontalCandidate.snapshot().items.none { it.index == index && it.text == text })
        val select = if (edit == null) selectionPort.selectionAction(index, text)
            else horizontalCandidate.selectEditedPhrase(edit.phrase)
        val session = service.inputSessionId
        val revision = segmentEdit.compositionRevision
        val layout = segmentEdit.currentLayoutKey()
        val position = holder.bindingAdapterPosition
        val total = candidateLayout.recyclerView.adapter?.itemCount ?: 0
        val displayed = holder.ui.text.text
        holder.itemView.contentDescription = if (position >= 0 && total > 0)
            "$displayed ${position + 1}/$total" else displayed
        holder.itemView.setOnClickListener {
            if (!attached || segmentEdit.segmentRewriteInFlight || session != service.inputSessionId ||
                revision != segmentEdit.compositionRevision || layout != segmentEdit.currentLayoutKey()
            ) return@setOnClickListener
            if (staleReading()) return@setOnClickListener
            if (FocusedOptions.isEdit(index) && (edit == null || edit.label != text || editList !== segmentEdit.focusedEdits ||
                focus != segmentEdit.tappedSegment || service.currentPreeditCode.lettersOnly() != originalCode ||
                HiddenCandidates.isHidden(text) || HiddenCandidates.isHidden(edit.phrase))) return@setOnClickListener
            select()
        }
        holder.itemView.setOnLongClickListener {
            if (!attached || segmentEdit.segmentRewriteInFlight || session != service.inputSessionId ||
                revision != segmentEdit.compositionRevision || layout != segmentEdit.currentLayoutKey()
            ) return@setOnLongClickListener true
            if (staleReading()) return@setOnLongClickListener true
            horizontalCandidate.showCandidateActionMenu(index, text, holder.ui)
            true
        }
    }

    override fun onDetached() {
        attached = false
        segmentEdit.detach()
        CandidatePageState.reset()
        // D4-C: the dropdown is gone, so its item count must not keep feeding the strip.
        ExpandedPageState.publishTotalItems(0)
        // G79: zeroing the grid total is not enough — ask the strip to re-evaluate its own
        // capacity now that the dropdown is gone.
        runCatching { bar.refreshCandidateStrip() }
            .onFailure { Timber.w(it, "refresh candidate page indicator failed") }
        bar.expandButtonStateMachine.push(
            ExpandedCandidatesDetached,
            ExpandedCandidatesEmpty to (horizontalCandidate.adapter.total == adapter.offset)
        )
        candidatesSubmitJob?.cancel()
        offsetJob?.cancel()
        remainderJob?.cancel()
        lastRealtimeRemainder = null
        candidateLayout.recyclerView.adapter = adapter
        candidateLayout.embeddedKeyboard.keyActionListener = null
        updateEmptyState()
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        // M-34：改段删除旧串时会短暂经过空组合；那是重写中的中间态，不能把展开窗收掉。
        if (empty && attached && !segmentEdit.segmentRewriteInFlight) {
            runCatching { windowManager.attachWindow(KeyboardWindow) }
                .onFailure { Timber.w(it, "attach keyboard after preedit cleared failed") }
        }
    }

    override fun enterAnimation(lastWindow: InputWindow): Transition? =
        if (disableAnimation) null else Fade(Fade.IN)

    // Never leave obsolete candidates over the newly attached keyboard.
    override fun exitAnimation(nextWindow: InputWindow): Transition? = null

    private companion object {
        /** Item 167: the repo already hardcodes the left column's 简拼/撤销 labels. */
        const val EMPTY_CANDIDATES = "没有更多候选"

        /** M-32：「单字」筛选后没有单字符候选时的空态。 */
        const val EMPTY_SINGLE_CHAR_CANDIDATES = "没有单字候选"

        const val LAYOUT_26_KEY = "26"

    }

}
