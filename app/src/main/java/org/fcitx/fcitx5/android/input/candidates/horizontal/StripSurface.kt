/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.candidates.expanded.window.BaseExpandedCandidateWindow
import org.fcitx.fcitx5.android.data.theme.*
import android.content.res.Configuration
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.View
import android.view.MotionEvent
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.CandidateChipTypes
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.bar.CandidateStripPolicy
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesUpdated
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.input.bar.ControlGestures
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidateSyllableText
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.FlexboxVerticalDecoration
import org.fcitx.fcitx5.android.data.prefs.HorizontalCandidateMode.AutoFillWidth
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.theme
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import kotlin.math.max
import timber.log.Timber

/** Owns strip layout, recycled cells and press lifetimes. No engine state is copied. */
internal class StripSurface(private val owner: HorizontalCandidateComponent) {
    private val host get() = owner.stripHost
    val fillStyle by AppPrefs.getInstance().keyboard.horizontalCandidateStyle

    /**
     * F4: resolved per read, not cached with `by lazy`.
     *
     * In split-screen and freeform windows the IME view is resized (and may rotate) without the
     * process or this component being recreated. A lazy value captured the orientation at first
     * render, so after a rotation the expanded grid kept the portrait span count and laid chips
     * out for the wrong width; the same bug appeared when dragging a freeform window across.
     */
    val maxSpanCountPref
        get() = AppPrefs.getInstance().keyboard.run {
            if (host.context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
                expandedCandidateGridSpanCount
            else
                expandedCandidateGridSpanCountLandscape
        }

    var layoutMinWidth = 0
    var layoutFlexGrow = 1f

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
        if (wordMode != HandleMode.ENABLED || host.englishMode || owner.paging.deepActive || owner.paging.stripPage != 0 ||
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
            view.scrollState != RecyclerView.SCROLL_STATE_IDLE || owner.touchGate.deferRender()) return false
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
        return if (host.engineTotal == 0 && local.size > 1 && childCount >= local.size) {
            local.size - 1
        } else {
            childCount
        }
    }

    /**
     * §12：展开箭头的唯一发布点。total 用翻页总量（stripPageItems），strip 用当前页条数，
     * 与 ◀ ▶ 翻页同一口径；nine-key 本地候选仍走 showExpandButtonForRun 的本地分支。
     */
    fun publishExpandState(total: Int, stripCount: Int) {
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
                hasMore, total, owner.lastRenderTotal, stripCount,
                CandidateStripPaging.pageCount(total, owner.paging.stripPageCapacity),
                owner.bar.expandSlotDebug()
            )
        }
        owner.bar.expandButtonStateMachine.push(
            ExpandedCandidatesUpdated,
            ExpandedCandidatesEmpty to !hasMore
        )
    }

    fun refreshExpanded(childCount: Int, fromLayout: Boolean = false) {
        // The candidate strip can still receive a local-candidate change while its window is
        // being torn down (nine-key clears its buffer from onDetachedFromWindow). Posting an
        // expansion event then makes the expanded window attach onto a detached parent.
        if (!view.isAttachedToWindow || view.windowToken == null) return
        // Re-layout alone must not reset an open grid to the top. Re-emit only when the words
        // that the grid needs to exclude change.
        val laidOutTexts = visibleStripTexts()
        if (!fromLayout || laidOutTexts != lastLaidOutStripTexts) {
            lastLaidOutStripTexts = laidOutTexts
            _expandedCandidateOffset.tryEmit(expandedOffset(childCount))
        }
        publishExpandState(adapter.total, childCount)
    }

    val adapter: HorizontalCandidateViewAdapter by lazy {
        object : HorizontalCandidateViewAdapter(owner.theme) {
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
                val type = owner.ranking.chipTypeOf(index, expected)
                val displayed = host.candidateText(index, expected)
                holder.itemView.contentDescription = "$displayed ${position + 1}/$itemCount"
                // Item 39: over-long words are shortened for the chip; the full text stays in
                // `expected` and is restored by the long-press menu header.
                holder.ui.text.text = if (index == NineKeyLocalCandidates.PLACEHOLDER_INDEX) {
                    // The pending spelling has no selection ticket. Show its complete live form.
                    displayed
                } else CandidateChipTypes.decorate(
                    CandidateSyllableText.ellipsize(displayed), type
                )
                holder.ui.text.paint.isFakeBoldText = false
                holder.ui.text.setTextColor(ThemeManager.prefs.fontInk(owner.theme.barInk))
                if (type != CandidateChipType.NORMAL) {
                    val label = StripPresentation.chipTypeLabelRes(type)?.let { host.context.getString(it) }
                    // Keep correction confidence available to screen readers without tinting the candidate.
                    val strength = if (type == CandidateChipType.SPELL) {
                        val percent = (owner.ranking.chipConfidenceOf(index) * 100).toInt().coerceIn(0, 100)
                        host.context.getString(R.string.candidate_spell_confidence, percent)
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
                bindWidth(holder, position, layoutMinWidth, layoutFlexGrow, isPendingWordIndex(index))
                var select = when {
                    isPendingWordIndex(index) -> owner.preview.pendingWordTap(index, expected)
                    index == NineKeyLocalCandidates.PLACEHOLDER_INDEX -> owner.preview.prefixTap(expected)
                    else -> owner.selection.selectionAction(index, expected)
                }
                holder.itemView.setOnClickListener {
                    val expanded = host.windowManager.currentInputWindow as? BaseExpandedCandidateWindow<*>
                    val local = expanded != null && !NineKeyLocalCandidates.code().isNullOrEmpty()
                    select()
                    if (local && host.windowManager.currentInputWindow === expanded &&
                        NineKeyLocalCandidates.code().isNullOrEmpty() && NineKeyLocalCandidates.preedit() == null) {
                        host.windowManager.attachWindow(org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow)
                    }
                }
                installLongPress(holder, index, expected, holder.ui) {
                    if (NineKeyLocalCandidates.hasLocalChips()) select = owner.selection.selectionAction(index, expected)
                }
            }
        }
    }

    private val wordRegion = KeyRef("bar", "words")
    private val wordMode by lazy(LazyThreadSafetyMode.NONE) { KeyBindings.handleMode(host.context, wordRegion) }

    // Anchor only a provisional word to the letters the user actually typed.
    // Acknowledging a prefix is not a new edit. Other rows still track the panel.
    private fun pressReading(): String =
        if (owner.preview.hasPendingWord()) host.preeditComponent.pendingSelectionCode() else host.panelPreedit

    private fun wordPressCurrent() = owner.touchGate.matches(
        host.service.inputSessionId, host.service.directEditGeneration, pressReading(),
        NineKeyLocalCandidates.code(), NineKeyLocalCandidates.preedit()
    )

    private fun releaseWordPress() {
        if (owner.touchGate.end()) view.post { host.requestRender() }
    }

    private fun installLongPress(holder: CandidateViewHolder, index: Int, text: String, ui: CandidateItemUi, capture: () -> Unit) {
        val view = holder.itemView
        (view.getTag(R.id.candidate_long_press_binding) as? CandidatePress)?.let(view::removeCallbacks)
        view.setTag(R.id.candidate_long_press_binding, null)
        CandidateLongPressAccessibility.clear(view)
        view.setOnTouchListener(null)
        if (isPendingWordIndex(index) || index == NineKeyLocalCandidates.PLACEHOLDER_INDEX || index == host.arithmeticCommittedIndex ||
            index == host.contextualUnitIndex) return
        lateinit var press: CandidatePress
        val session = host.service.inputSessionId
        val connection = host.service.currentInputConnection
        fun bindingCurrent(): Boolean =
            view.getTag(R.id.candidate_long_press_binding) === press &&
                holder.bindingAdapter === adapter &&
                CandidateLongPressIdentity.matches(holder.bindingAdapterPosition, index, text, adapter.nativeIndices, adapter.candidates) &&
                session == host.service.inputSessionId && connection === host.service.currentInputConnection &&
                host.service.isInputViewShown && view.isAttachedToWindow && view.isShown
        fun openBasic() {
            // 二.7：😊 入口的「长按展开」与点击同一出口，长按也只打开表情窗，不出候选菜单。
            if (CandidateEmoji.isEntry(index)) {
                host.openEmojiPicker()
            } else {
                owner.showCandidateActionMenu(index, text, ui)
            }
        }
        press = CandidatePress(view, { host.candidateRevision }, ::bindingCurrent, ::openBasic)
        view.setTag(R.id.candidate_long_press_binding, press)
        if (CandidateEmoji.isEntry(index) || CandidateMenuPolicy.reactsToLongPress(text, host.passwordFieldNow(), false)) {
            CandidateLongPressAccessibility.bind(view,
                current = { press.current() && (CandidateEmoji.isEntry(index) ||
                    CandidateMenuPolicy.reactsToLongPress(text, host.passwordFieldNow(), false)) },
                activate = press::activate)
        }
        press.onPress = capture
        owner.bar.controls.bind(view, wordRegion, native = { press.onTouch(view, it) },
            capture = capture, current = { bindingCurrent() && wordPressCurrent() },
            onSettled = ::releaseWordPress, original = { gesture ->
                when (gesture) {
                    KeyGesture.TAP -> view.performClick()
                    KeyGesture.HOLD -> press.activate()
                    KeyGesture.LEFT -> owner.paging.pageCandidates(1)
                    KeyGesture.RIGHT -> owner.paging.pageCandidates(-1)
                    else -> Unit
                }
            })
    }

    val layoutManager: FlexboxLayoutManager by lazy {
        object : FlexboxLayoutManager(host.context) {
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

    val dividerDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val intrinsicSize = max(1, host.context.dp(1))
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            owner.theme.bind(paint) { target, palette -> target.color = palette.dividerColor }
        }
    }

    val groupDecoration by lazy { CandidateGroupDecoration(dividerDrawable) { owner.theme.iceKeyboardPalette() != null } }

    val view: RecyclerView by lazy {
        object : RecyclerView(host.context) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                // Disabling a ViewGroup alone does not prevent dispatch to its children.
                if (wordMode == HandleMode.OFF) return true
                val action = ev.actionMasked
                if (action == MotionEvent.ACTION_DOWN) {
                    owner.touchGate.begin(host.service.inputSessionId, host.service.directEditGeneration, pressReading(),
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
                    if (!owner.bar.controls.waitingFor(wordRegion)) releaseWordPress()
                }
                return handled
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                if (BuildConfig.DEBUG) NineKeyPerf.attach(host.context)
                owner.spellPreferences.registerOnSharedPreferenceChangeListener(owner.spellPreferenceListener)
                if (!SpellSuggest.enabled(host.context)) owner.queries.scheduleSpell(host.panelPreedit, eligible = false)
                if (host.panelPreedit.isNotEmpty()) {
                    owner.queries.scheduleWordQueries(host.panelPreedit)
                    host.requestRender()
                }
            }

            override fun onDetachedFromWindow() {
                restoreGridPicker()
                owner.touchGate.end()
                owner.queries.clearCandidateRefinements()
                owner.spellPreferences.unregisterOnSharedPreferenceChangeListener(owner.spellPreferenceListener)
                super.onDetachedFromWindow()
            }

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (fillStyle == AutoFillWidth && owner.paging.emailPageChips.isEmpty()) {
                    val maxSpanCount = maxSpanCountPref.getValue().coerceAtLeast(CandidateChipBudget.COMPACT_SPANS)
                    layoutMinWidth = w / maxSpanCount - dividerDrawable.intrinsicWidth
                }
                // U4: the per-position widths depend on the real strip width. Publish it and
                // rebind once it changes (rotation, split screen, unfolded foldable), otherwise
                // the chips would keep the pre-layout widths computed from the display fallback.
                val candidateAdapter = this@StripSurface.adapter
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
                if (w != oldw) host.requestRender()
            }

        }.apply {
            id = R.id.candidate_view
            ControlGestures.applyMode(this, wordMode)
            itemAnimator = null
            adapter = this@StripSurface.adapter
            layoutManager = this@StripSurface.layoutManager
            addItemDecoration(FlexboxVerticalDecoration(dividerDrawable) { owner.theme.iceKeyboardPalette() != null })
            addItemDecoration(groupDecoration)
            // v0.5.8：邮箱后缀行只能靠本行翻页；OnItemTouchListener 在 RecyclerView 自己的
            // onInterceptTouchEvent 之前收到 MOVE，手指落在子 chip 上也能可靠翻页。
            addOnItemTouchListener(
                CandidateStripSwipeListener(this) { delta -> owner.paging.pageCandidates(delta) }
            )
        }
    }
}
