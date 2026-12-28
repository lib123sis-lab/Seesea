/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import org.fcitx.fcitx5.android.input.bar.ControlGestures
import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import org.fcitx.fcitx5.android.ui.common.glassPopup
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.descendants
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.data.theme.iceKeyboardPalette
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import timber.log.Timber

/**
 * A: one syllable split of the current digit run, with the data the column needs to render it.
 * [rawIndex] points into the keyboard's full segmentation list; [candidateCount] is computed by
 * the host when publishing so the column never scans a table itself.
 */
data class NineKeySideSegmentation(
    val text: String,
    val rawIndex: Int,
    val initials: String,
    val candidateCount: Int,
    val locked: Boolean = false,
    /** Whole-run word for this split, when the DP produced one; the column shows it instead of the spelling. */
    val word: String? = null,
) {
    val syllables: Int get() = text.count { it == ' ' } + 1
}

/**
 * The adjustable 48–56dp column left of the 3x3 nine-key grid.
 *
 * It has three states, all driven by the host keyboard:
 * - idle: a vertically scrollable punctuation band, four slots per screen, fixed showcase order
 *   (`'` `;` `"` `……` first); scrolling moves only this column and refreshes nothing;
 * - letters: after the first digit, the letters carried by that key (A/B/C …);
 * - segmentations: the best three syllable splittings of the current digit run.
 *
 * When the run cannot be split into syllables the column shows a tappable 「简拼」 hint instead
 * of turning blank. The width (48–56dp, default 48dp) is read from this column's own
 * preferences; there is no settings UI for it.
 *
 * In letters/hints/segmentation states a downward swipe asks the candidate bar to expand and an
 * upward swipe collapses it again; the keyboard wires both callbacks to the 26-key expand button
 * implementation so there is only one expansion code path. In segmentation mode the vertical
 * swipe instead walks the adjacent splits; the 500 ms long-press still opens the full split panel.
 * The idle symbol band keeps vertical drags for its own scroll instead of expanding candidates.
 */
@SuppressLint("ViewConstructor")
class NineKeySideColumn(
    context: Context,
    private val theme: Theme,
    private val onPunctuation: (String) -> Unit,
    private val onOpenSymbols: () -> Unit,
    private val onSegmentationSelected: (Int) -> Unit,
    private val onLetterSelected: (Char) -> Unit,
    private val onExpand: () -> Unit,
    private val onCollapse: () -> Unit,
) : LinearLayout(context) {

    private enum class Mode { IDLE, LETTERS, SEGMENTS, HINTS, SYLLABLES, EMPTY }

    companion object {
        internal const val PREFS = "nine-key-side-column"
        internal const val KEY_WIDTH_DP = "width_dp"
        private const val SWIPE_THRESHOLD_DP = 18f
        private const val SEGMENT_SWIPE_DP = 24f
        private const val EDGE_DRAG_DP = 6f
        /** 实锤 2：左栏最多铺 4 行音节候选，其余滚动可达。 */
        private const val MAX_SYLLABLE_ROWS = 4
        internal const val MIN_WIDTH_DP = 48
        internal const val MAX_WIDTH_DP = 56
        /**
         * M-26 §10：九键左栏的初始四项，顺序固定为 `'` `;` `"` `……`，**不随使用频率或滑动改变**。
         *
         * 与 26 键展开窗体的左列（拼音音节备选，数据源是
         * [org.fcitx.fcitx5.android.input.preedit.PreeditSegmentEditor] 的切分结果）是两套完全
         * 独立的数据源：这里只有固定符号，那里只有真实拼音备选。任何一边都不得把另一边的列表
         * 当作默认值来源（历史上左栏默认值曾被 26 键展开列的「符号列」复用，导致九键初始项被污染）。
         */
        /**
         * M-26 修正：九键左栏是一条**垂直可滚动**的符号窄带，一屏正好 [IDLE_VISIBLE_SLOTS] 项。
         *
         * 前四项是滚动位置 0 时露出的初始项，按 Gboard 参考布局换成 `'` `;` `"` `……`
         * （英文标点在前、省略号随后），其后的常用中文标点只有往下滚才会出现，滚到底为止、
         * 不循环（ScrollView 不在首尾回绕）。
         *
         * 与 26 键展开窗体的左列（拼音音节备选，数据源是
         * [org.fcitx.fcitx5.android.input.preedit.PreeditSegmentEditor] 的切分结果）是两套完全
         * 独立的数据源：这里只有固定符号，那里只有真实拼音备选。任何一边都不得把另一边的列表
         * 当作默认值来源（历史上左栏默认值曾被 26 键展开列的「符号列」复用，导致九键初始项被污染）。
         */
        internal val IDLE_SYMBOLS: List<String> = listOf(
            "'", ";", "\"", "……", "～",
            "？", "！", "，", "。", "、",
            "：", "（", "）", "《", "》",
            "“", "”", "‘", "’",
            "—", "·", "「", "」", "【", "】",
        )

        /** M-26：符号窄带一屏的项数；每项高度 = 栏高 / 这个数。 */
        internal const val IDLE_VISIBLE_SLOTS = 4
        val KEY_LETTERS = mapOf(
            '2' to "abc", '3' to "def", '4' to "ghi", '5' to "jkl",
            '6' to "mno", '7' to "pqrs", '8' to "tuv", '9' to "wxyz",
        )
    }

    // 用户反馈 ①（r10）：编辑态点音节项无效。父栏直接接管 SYLLABLES 的手势并按槽位命中，
    // 不再依赖子 TextView 的点击分发（子视图在部分机型上收不到 DOWN）。
    private var syllableTaps: List<Pair<String, () -> Unit>> = emptyList()

    private var mode = Mode.IDLE
    /**
     * Render signatures for the hot column states. Fast nine-key tapping republishes the same
     * splits/letters several times per frame (the strip, the segmentation memo and the DP plan
     * all call back); rebuilding the child views each time made rapid taps stutter. When the
     * payload is byte-identical to what is already on screen the column now returns early.
     */
    private var renderedSegments: String? = null
    private var renderedLetters: Char? = null
    private var segments: List<NineKeySideSegmentation> = emptyList()

    /** Label of the highlighted split row, so the host can replace the spelling with the word. */
    private var activeRowLabel: TextView? = null
    private var selectedSegment = 0
    private var typedCount = 0
    private var maxLength = 0

    /** D: long-press panel / A lock and L4 「更多」 share the same handler. */
    var onSegmentationLocked: ((NineKeySideSegmentation) -> Unit)? = null

    /** D: raw index selected from the full split panel. */
    var onSegmentationRawSelected: ((Int) -> Unit)? = null

    /** D: initials hint tapped; keyboard filters by the initials string. */
    var onInitialsSelected: ((String) -> Unit)? = null
    var visibleInitials: List<NineKeySideSegmentation> = emptyList()
        private set

    /** #2: a split row tap also reports that split's compact initials (`mr`, `nr`). */
    var onSegmentationInitials: ((String) -> Unit)? = null

    /** L4: panel rows not visible in the column can ask the host for their count lazily. */
    var onSegmentationCount: ((NineKeySideSegmentation) -> Int)? = null

    /** G: the `6/6` counter tapped; keyboard commits the whole digit run. */
    var onCommitAll: (() -> Unit)? = null

    /** B: vertical swipe on a segmentation row asks for the adjacent split (+1 / -1). */
    var onSegmentationSwipe: ((Int) -> Unit)? = null

    /**
     * #49: the host keyboard has no "query by initials" callback yet. Tapping the 「简拼」 hint
     * invokes this hook; it stays inert until the keyboard is wired to it. The keyboard should
     * pass the digit run (or the compact initials) when it calls [showEmpty].
     */
    var onAbbrevHintClick: (() -> Unit)? = null

    /**
     * L5: width requested by the host keyboard or a settings entry, a continuous 48–56dp value.
     * Safe to set before the first measure; the column re-measures itself.
     */
    /** L5: host layout hook; fires whenever the persisted 48–56dp width changes. */
    var onWidthChanged: ((Int) -> Unit)? = null

    var requestedWidthDp: Int
        get() = widthDp
        set(value) {
            val resolved = value.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
            if (resolved == widthDp) return
            widthDp = resolved
            prefs().edit { putInt(KEY_WIDTH_DP, resolved) }
            onWidthChanged?.invoke(resolved)
        }

    private var widthDp = NineKeySideColumnLogic.widthForFontScale(
        context.resources.configuration.fontScale,
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_WIDTH_DP, 0),
    )

    private val gestures by lazy(LazyThreadSafetyMode.NONE) {
        NineKeySideGestures(
            this, dp(SWIPE_THRESHOLD_DP), dp(SEGMENT_SWIPE_DP), dp(EDGE_DRAG_DP),
            onExpand, onCollapse, ::moveSegmentation,
            widthDp = { widthDp },
            resize = { requestedWidthDp = it },
            saveWidth = { prefs().edit { putInt(KEY_WIDTH_DP, widthDp) } },
            targets = { if (mode == Mode.SYLLABLES) syllableTaps else emptyList() },
        )
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER

        setWillNotDraw(false)
        clipToPadding = false
        clipChildren = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // The host owns both the side width and all four row margins. An
        // unmodified column retains its proportional width on reattachment.
        if (prefs().getInt(KEY_WIDTH_DP, 0) > 0) onWidthChanged?.invoke(widthDp)
    }

    /** Preserve the column surface across symbol and reading changes. */
    private fun beginMode(next: Mode) {
        if (mode == next) {
            animate().cancel()
            alpha = 1f
            return
        }
        mode = next
        invalidate()
        activeRowLabel = null
        if (next != Mode.SEGMENTS) renderedSegments = null
        if (next != Mode.SYLLABLES) syllableTaps = emptyList()
        if (next != Mode.LETTERS) renderedLetters = null
        if (next != Mode.HINTS) visibleInitials = emptyList()
        if (next != Mode.IDLE) idleSlotColumn = null
        animate().cancel()
        // Do not blank the whole strip while rapid input changes the active reading.
        alpha = 1f
    }

    /**
     * M-26：每次重建左栏都换一代点击令牌。旧视图即使还留着点击回调（异步重绘/滑动取消都
     * 可能让同一次抬手落到两个视图上），令牌不匹配就丢弃，保证「点一项只插入一次」。
     */
    private var idleTapGeneration = 0

    /** 符号窄带的条目容器；滚动位置在连续 idle 渲染之间由 [savedIdleScrollY] 续上。 */
    private var idleSlotColumn: LinearLayout? = null
    private var savedIdleScrollY = 0
    private var idleControls: ControlGestures? = null
    private val idleRef = KeyRef(requireNotNull(KeyLayout.NINE.modeId), "side")

    // Bound only in the real IME. The editor keeps the whole column reachable.
    private var columnMode = HandleMode.ENABLED
    internal fun bindIdleControls(controls: ControlGestures) {
        if (idleControls === controls) return
        columnMode = KeyBindings.handleMode(context, idleRef)
        isEnabled = columnMode != HandleMode.OFF
        importantForAccessibility = if (isEnabled) IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        invalidate()
        idleControls = controls
        if (mode != Mode.IDLE) return
        val slots = idleSlotColumn ?: return
        for (i in 0 until slots.childCount) bindIdleItem(slots.getChildAt(i), idleTapGeneration)
    }

    /** Custom touches apply only to the idle punctuation rail. The composition-time
     * syllable picker, segment locks and the resize edge retain their own gestures. */
    private fun bindIdleItem(item: View, generation: Int) {
        idleControls?.bind(item, idleRef, original = { gesture ->
            when (gesture) {
                KeyGesture.TAP -> item.performClick()
                KeyGesture.HOLD -> item.performLongClick()
                KeyGesture.UP, KeyGesture.DOWN -> {
                    val delta = if (gesture == KeyGesture.UP) item.height else -item.height
                    (item.parent?.parent as? ScrollView)?.smoothScrollBy(0, delta)
                }
                else -> Unit
            }
        }, current = { mode == Mode.IDLE && idleTapGeneration == generation })
    }

    /**
     * Idle state: a vertically scrollable symbol band (M-26 修正).
     *
     * 一屏正好 [IDLE_VISIBLE_SLOTS] 项，滚动位置 0 时可见的就是 `'` `;` `"` `……`；往下滚露出
     * 其余常用中文标点。条目本身不再挂 [attachSwipe]——那会把竖直拖动解释成「展开候选」，
     * 既打断滚动又会刷新候选（用户要求滚动不改变 buffer、不刷新候选）。
     */
    fun showIdle() {
        // 连续两次 idle 渲染（点完一个符号，buffer 变化）之间保持滚动位置；从别的状态回来时
        // 回到顶部，满足「初始滚动位置 0，露出前四项」。
        val keepScroll = mode == Mode.IDLE
        beginMode(Mode.IDLE)
        removeAllViews()
        val generation = ++idleTapGeneration
        val slots = LinearLayout(context).apply { orientation = VERTICAL }
        val symbols = if (theme.iceKeyboardPalette() != null) {
            (listOf("，", "。", "？", "！") + IDLE_SYMBOLS).distinct()
        } else IDLE_SYMBOLS
        symbols.forEach { punctuation ->
            slots.addView(punctuationItem(punctuation, generation))
        }
        val scroll = SymbolBandScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            isFillViewport = false
            clipToPadding = false
        }
        scroll.addView(slots, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        idleSlotColumn = slots
        layoutIdleSlots()
        val restore = if (keepScroll) savedIdleScrollY else 0
        savedIdleScrollY = restore
        if (restore > 0) {
            scroll.post {
                val max = (slots.height - scroll.height).coerceAtLeast(0)
                scroll.scrollTo(0, restore.coerceAtMost(max))
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (mode == Mode.IDLE) layoutIdleSlots()
    }

    /**
     * M-26：每项高度 = 栏高 / [IDLE_VISIBLE_SLOTS]，所以滚动 0 位时前四项恰好铺满可见区域。
     * 高度还没测量出来时直接返回，等 [onSizeChanged] 再补一次。
     */
    private fun layoutIdleSlots() {
        val slots = idleSlotColumn ?: return
        val slot = NineKeySideColumnLogic.idleSlotHeight(height) ?: return
        for (index in 0 until slots.childCount) {
            val child = slots.getChildAt(index)
            val params = child.layoutParams as? LayoutParams ?: continue
            if (params.height == slot && params.topMargin == 0 && params.bottomMargin == 0) continue
            params.height = slot
            params.topMargin = 0
            params.bottomMargin = 0
            child.layoutParams = params
        }
    }

    /** 窄带自己的滚动监听：只记位置，不通知 host（不刷新候选、不动 buffer）。 */
    private inner class SymbolBandScrollView(context: Context) : ScrollView(context) {
        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            savedIdleScrollY = t
            this@NineKeySideColumn.invalidate()
        }
    }

    /** After the first digit: the letters carried by that key, each one tappable. */
    fun showLetters(digit: Char) {
        if (mode == Mode.LETTERS && renderedLetters == digit && childCount > 0) return
        beginMode(Mode.LETTERS)
        renderedLetters = digit
        removeAllViews()
        val letters = KEY_LETTERS[digit] ?: return
        letters.forEach { letter ->
            val view = splitRows.baseItem(letter.toString(), 18f)
            view.setOnClickListener {
                if (mode == Mode.LETTERS && renderedLetters == digit && view.parent === this) {
                    onLetterSelected(letter)
                }
            }
            view.contentDescription = letter.toString()
            addChild(view)
        }
    }

    /** A1: compatibility overload for callers that only have display strings. */
    fun showSegmentations(segmentations: List<String>, selected: Int) {
        showSegmentations(
            segmentations.mapIndexed { index, text ->
                NineKeySideSegmentation(text, index, "", 0)
            },
            selected,
            0,
            0,
        )
    }

    /**
     * Composing state: sorted splits with candidate-count badges, a `typed/max` counter (G),
     * and a 「更多 n」 row (L4). The column keeps a fixed three-row height; extra rows scroll
     * inside the column instead of growing the keyboard (L7).
     */
    fun showSegmentations(
        rows: List<NineKeySideSegmentation>,
        selected: Int,
        typed: Int = 0,
        longest: Int = 0,
        literalHint: String? = null,
    ) {
        if (rows.isEmpty()) {
            showEmpty()
            return
        }
        val signature = buildString(64) {
            append(literalHint ?: "").append('#')
            rows.forEach {
                append(it.text).append('|').append(it.initials).append('|')
                append(it.candidateCount).append('|').append(if (it.locked) '1' else '0').append(';')
            }
            append('#').append(selected).append(',').append(typed).append(',').append(longest)
        }
        if (mode == Mode.SEGMENTS && renderedSegments == signature && childCount > 0) return
        beginMode(Mode.SEGMENTS)
        renderedSegments = signature
        segments = rows
        selectedSegment = selected.coerceIn(0, rows.lastIndex)
        typedCount = typed
        maxLength = longest
        removeAllViews()

        val inner = LinearLayout(context).apply { orientation = VERTICAL }
        // G73: the typed/max row reads as a page number (`17/17`) on device, so it never enters
        // the column; the policy rejects any slash-bearing text.
        NineKeySideColumnPolicy.counterText(typed, longest)?.let { inner.addView(splitRows.counterItem(it)) }
        // 用户：左栏第一行要能看出「我按的是哪几个键」。这里放整串的字面字母（gai），
        // 下面的切分行才是 DP 按字典推出的中文。点它不改变切分，所以是非点击的提示行。
        NineKeySideColumnPolicy.literalHint(literalHint)?.let { inner.addView(splitRows.hintItem(it)) }
        rows.take(3).forEachIndexed { index, row ->
            inner.addView(splitRows.segmentRow(row, index, active = index == selectedSegment))
        }
        if (rows.size > 3) inner.addView(splitRows.moreItem(rows.size))

        val scroll = ScrollView(context).apply {
            setOnScrollChangeListener { _, _, _, _, _ -> this@NineKeySideColumn.invalidate() }
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            addView(inner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Replace the highlighted split's spelling with the whole-run word the DP chose (无语, 喜欢 …).
     * The split list itself is unchanged; a null word restores the spelling.
     */
    fun setActiveWord(word: String?) {
        val label = activeRowLabel ?: return
        val fallback = segments.getOrNull(selectedSegment)?.text
        label.text = word ?: fallback ?: return
    }

    /**
     * Letter/phonetic hints for the current digit run. G73: only key-map entries may enter the
     * column — anything the policy rejects (page counters, digits, over-long or whole-sentence
     * text) is dropped, and an all-filtered list leaves the column empty instead of showing a
     * stray candidate.
     */
    /**
     * Gboard 对齐（实锤 2）：输入态左栏 = 最后一个音节的同键位候选。
     *
     * 与 [showInitialsHints] 的「整串/首音节混合行」是两条路径：这里每行就是一个可点的音节，
     * 左对齐、共用圆角底板、16f；点一行只替换所选音节（调用方负责
     * 改段），不触发整串重新解码。
     */
    fun showSyllableCandidates(items: List<String>, selected: String? = null, onPick: (String) -> Unit) {
        if (items.isEmpty()) {
            showEmpty()
            return
        }
        beginMode(Mode.SYLLABLES)
        removeAllViews()
        items.take(MAX_SYLLABLE_ROWS).forEach { text ->
            // M-25：12% 窄栏放不下 tang/zhuang 这类长音节时，TextView 会折成两行
            //（tan + g）并被槽位裁切。候选必须单行完整可读：用与键面同款的
            // AutoScaleTextView 等比缩到槽宽，而不是换行或截断。
            val view = AutoScaleTextView(context).apply {
                this.text = text
                textSize = 16f
                scaleMode = AutoScaleTextView.Mode.Proportional
                // 用户反馈 ①：文字在块内居中；块 = 槽位矩形，点击热区也就是这块。
                gravity = Gravity.CENTER
                markSelection(this, text == selected)
                typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                KeyboardTypeface.apply(this)
                setPadding(dp(2f), 0, dp(2f), 0)
                // 用户反馈 ①④：4 个槽位等分整栏、从第 1 行开始；间距取主键盘 keyVerticalMargin。
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    val gap = verticalGap
                    topMargin = gap
                    bottomMargin = gap
                }
            }
            view.contentDescription = text
            view.isClickable = true
            view.isFocusable = false
            view.setOnClickListener {
                Timber.d("ninekey side slot tap text=%s", text)
                onPick(text)
            }
            addChild(view)
        }
        // 空位占位：候选不足 4 项时保持 4 行等高，第 1 行就是第一个候选。
        repeat(MAX_SYLLABLE_ROWS - items.take(MAX_SYLLABLE_ROWS).size) {
            addChild(TextView(context).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    val gap = verticalGap
                    topMargin = gap
                    bottomMargin = gap
                }
            })
        }
        // 用户反馈 ①（r10）：父栏接管编辑态点击（child 点击在真机收不到），
        // 槽位命中按实际 child 矩形算，占位空行返回 null。
        syllableTaps = items.take(MAX_SYLLABLE_ROWS).map { text -> text to { onPick(text) } }
        // 装机自查：槽位在屏幕上的真实位置/尺寸（用户反馈 ①，下轮日志可直接定位裁剪来源）。
        post {
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val loc = IntArray(2)
                child.getLocationOnScreen(loc)
                Timber.d(
                    "ninekey side slot %d screen=[%d,%d] size=%dx%d", i,
                    loc[0], loc[1], child.width, child.height
                )
            }
        }
    }

    fun showInitialsHints(
        rows: List<NineKeySideSegmentation>,
        currentSentence: String? = null,
        selectableSegmentations: Boolean = false,
        selectedInitials: String? = null,
    ) {
        val visible = NineKeySideColumnPolicy.sanitize(rows, currentSentence).take(3)
        if (visible.isEmpty()) {
            showEmpty()
            return
        }
        // A late candidate refresh must not replace the view under a finger.
        fun mark(view: TextView, row: NineKeySideSegmentation) {
            val selected = !selectableSegmentations && row.initials == selectedInitials
            if (view.isSelected != selected) {
                markSelection(view, selected)
                view.paint.isFakeBoldText = selected
                view.invalidate()
            }
        }
        if (!selectableSegmentations && mode == Mode.HINTS && visible == visibleInitials &&
            childCount == visible.size) {
            visible.forEachIndexed { index, row -> mark(getChildAt(index) as TextView, row) }
            return
        }
        beginMode(Mode.HINTS)
        visibleInitials = if (selectableSegmentations) emptyList() else visible
        removeAllViews()
        visible.forEach { row ->
            val view = splitRows.baseItem(row.text, 12f, fitHint = true)
            view.maxLines = 1
            view.contentDescription = row.text
            mark(view, row)
            view.setOnClickListener {
                if (view.parent !== this || mode != Mode.HINTS) return@setOnClickListener
                if (selectableSegmentations) {
                    val displayIndex = rows.indexOfFirst { it.rawIndex == row.rawIndex }
                    if (displayIndex >= 0) onSegmentationSelected(displayIndex)
                } else onInitialsSelected?.invoke(row.initials)
            }
            addChild(view)
        }
    }

    /**
     * Composing without a usable segmentation: keep the column blank.
     *
     * It used to render a tappable 「简拼」 hint, but users read that text as a stray candidate, so
     * the column now stays empty and the abbreviation lookup still runs from the candidate strip.
     */
    fun showEmpty() {
        if (mode == Mode.EMPTY && childCount == 0) return
        beginMode(Mode.EMPTY)
        removeAllViews()
    }

    /** L3: request focus back into the column after the expanded window closes. */
    fun requestFocusForSegments() {
        isFocusableInTouchMode = true
        requestFocus()
        if (segments.isNotEmpty()) {
            announceForAccessibility("切分列表")
        }
    }
    private val splitRows by lazy(LazyThreadSafetyMode.NONE) {
        NineKeySplitRows(
            context, gestures, { slotBackground(active = true) }, ::applySideInk,
            setActiveLabel = { activeRowLabel = it },
            commitAll = { onCommitAll?.invoke() },
            select = { initials, index ->
                onSegmentationInitials?.invoke(initials)
                onSegmentationSelected(index)
            },
            showAllSplits = ::showAllSplits,
        )
    }

    /** L4 / D: the same full-split panel for long-press and the 「更多」 row (max 12). */
    private fun showAllSplits(anchor: View, target: NineKeySideSegmentation? = null) {
        val rows = segments.take(12)
        if (rows.isEmpty()) return
        val lockTarget = target ?: segments.getOrNull(selectedSegment)
        // Diagnostics: the split panel used to crash the IME on some devices when the anchor was
        // already detached or the popup could not attach to the IME window. Every step is guarded
        // and recorded so the next report carries an actionable stack instead of a silent exit.
        try {
            val popup = glassPopup(context, anchor)
            rows.forEachIndexed { menuIndex, row ->
                val count = row.candidateCount.takeIf { it > 0 } ?: runCatching {
                    onSegmentationCount?.invoke(row)
                }.getOrNull() ?: 0
                popup.menu.add(Menu.NONE, menuIndex, menuIndex, "${row.text}  ·$count")
            }
            val lockIndex = rows.size
            val lockTitle = if (lockTarget?.locked == true) "解锁此切分" else "锁定此切分"
            popup.menu.add(Menu.NONE, lockIndex, 100, lockTitle)
            popup.setOnMenuItemClickListener { item ->
                runCatching {
                    if (item.itemId == lockIndex) {
                        lockTarget?.let { onSegmentationLocked?.invoke(it) }
                        return@runCatching true
                    }
                    val row = rows.getOrNull(item.itemId) ?: return@runCatching false
                    val displayIndex = segments.indexOfFirst { it.rawIndex == row.rawIndex }
                    if (displayIndex >= 0) {
                        onSegmentationSelected(displayIndex)
                    } else {
                        onSegmentationRawSelected?.invoke(row.rawIndex)
                    }
                    true
                }.getOrElse { t ->
                    reportSplitFailure("menu", t)
                    false
                }
            }
            popup.show()
        } catch (t: Throwable) {
            reportSplitFailure("show", t)
            // Fall back to an inline list so 「更多」 still works when the popup cannot attach.
            runCatching { showSegmentations(rows, selectedSegment, typedCount, maxLength) }
        }
    }

    private fun reportSplitFailure(step: String, t: Throwable) {
        timber.log.Timber.e(t, "nine-key split panel failed at %s (rows=%d, attached=%s)",
            step, segments.size, isAttachedToWindow)
        runCatching {
            org.fcitx.fcitx5.android.core.DebugBus.record(
                "ninekey.split",
                "$step rows=${segments.size} attached=$isAttachedToWindow ${t::class.java.simpleName}: ${t.message}",
            )
        }
    }

    private fun punctuationItem(punctuation: String, generation: Int): TextView {
        val view = InkCenteredTextView(context)
        view.text = punctuation
        // 用户反馈：左栏每个槽位要跟退格键同款的半透明圆角块，文字块内居中。
        view.textSize = 16f
        view.alignLeft = false
        view.gravity = Gravity.CENTER
        applySideInk(view, false)
        view.typeface = Typeface.DEFAULT
        KeyboardTypeface.apply(view)
        view.setPadding(dp(2f), 0, dp(2f), 0)
        view.background = null
        // M-26 修正：高度由 [layoutIdleSlots] 改成「栏高 / 4」；窄带里没有背景块、没有分割线，
        // 只有居中的符号。minimumHeight 会把 4 项撑出可见区域，所以这里不设。
        view.includeFontPadding = false
        view.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(48f))
        view.setOnClickListener {
            // M-26: one tap = one insertion. A stale view from the previous idle render (the
            // column re-renders on every buffer change) must not fire a second time.
            if (generation != idleTapGeneration) return@setOnClickListener
            onPunctuation(punctuation)
        }
        view.setOnLongClickListener {
            onOpenSymbols()
            true
        }
        view.contentDescription = punctuation
        bindIdleItem(view, generation)
        return view
    }

    // 左栏共用圆角底板，分隔线随拼音列表滚动。
    private lateinit var sideStyle: KeycapStyle
    private fun markSelection(label: TextView, selected: Boolean) {
        label.isSelected = selected
        val tinted = selected && sideStyle.opacity > 0 &&
            (if (theme is Theme.Runtime) theme.accent != null else sideStyle.primaryColor != null)
        label.background = if (tinted) slotBackground(active = true) else null
        applySideInk(label, tinted)
    }

    private fun applySideInk(label: TextView, active: Boolean) {
        label.setKeyLegend(sideInk(active), sideStyle.opacity)
    }

    private fun sideInk(active: Boolean): Int {
        if (sideStyle.opacity == 0) return sideStyle.readableInk(
            theme.keyTextColor, android.graphics.Color.TRANSPARENT, theme.backgroundColor, dimDeck = !glass)
        val key = when {
            active -> theme.accentKeyBackgroundColor
            glass -> androidx.core.graphics.ColorUtils.setAlphaComponent(theme.keyBackgroundColor, 120)
            else -> theme.altKeyBackgroundColor
        }
        val ink = if (active) theme.accentKeyTextColor else theme.altKeyTextColor
        val surface = sideStyle.visibleSurface(key, theme.backgroundColor, dimDeck = !glass)
        if (androidx.core.graphics.ColorUtils.calculateContrast(ink, surface) >= 4.5) return ink
        return if (androidx.core.graphics.ColorUtils.calculateContrast(android.graphics.Color.WHITE, surface) >= 4.5)
            android.graphics.Color.WHITE else android.graphics.Color.BLACK
    }
    private val landscape get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    private val verticalGap get() = with(ThemeManager.prefs) {
        dp((if (landscape) keyVerticalMarginLandscape else keyVerticalMargin).getValue().toFloat())
    }
    private val glass = ThemeManager.glassActive
    private val sideGap = ThemeManager.prefs.run {
        dp((if (landscape) keyHorizontalMarginLandscape else keyHorizontalMargin).getValue().toFloat())
    }
    private var columnSurface: Drawable? = null
    private val columnInset = verticalGap
    private val separator = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = resources.displayMetrics.density.coerceAtLeast(1f)
    }

    init {
        theme.bind(this) { column, palette -> column.refreshPalette(palette) }
    }

    // Repaint existing targets in place. Their listeners, gestures and scroll offsets
    // must survive a day/night or saved-theme change during composition.
    private fun refreshPalette(palette: Theme) {
        sideStyle = KeycapStyle.read(context, palette.name)
        columnSurface = null
        separator.color = sideInk(false)
        separator.alpha = 76 * sideStyle.opacity / 100
        for (label in descendants.filterIsInstance<TextView>()) {
            if (label === activeRowLabel) {
                (label.parent as? View)?.background = slotBackground(active = true)
                applySideInk(label, true)
            } else markSelection(label, label.isSelected)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (columnMode != HandleMode.ENABLED || childCount == 0) return
        val surface = columnSurface ?: slotBackground().also { columnSurface = it }
        surface.setBounds(paddingLeft, 0, width - paddingRight, height)
        surface.draw(canvas)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (columnMode != HandleMode.ENABLED || childCount == 0) return
        val scroller = getChildAt(0) as? ScrollView
        val rows = scroller?.getChildAt(0) as? LinearLayout ?: this
        val dy = if (scroller == null) 0 else scroller.top + rows.top - scroller.scrollY
        val inset = columnInset
        val edge = paddingLeft + dp(6f) + if (glass) sideGap else 0
        val save = canvas.save()
        canvas.clipRect(0, inset, width, height - inset)
        super.dispatchDraw(canvas)
        for (i in 1 until rows.childCount) {
            val y = dy + (rows.getChildAt(i - 1).bottom + rows.getChildAt(i).top) * .5f
            if (y >= height - inset) break
            if (y > inset && width > edge * 2) {
                canvas.drawLine(edge.toFloat(), y, (width - edge).toFloat(), y, separator)
            }
        }
        canvas.restoreToCount(save)
    }

    private fun slotBackground(active: Boolean = false): Drawable {
        val color = when {
            active -> theme.accentKeyBackgroundColor
            glass -> theme.keyBackgroundColor
            else -> theme.altKeyBackgroundColor
        }
        val prefs = ThemeManager.prefs
        if (glass) {
            val radius = when {
                sideStyle.roundness > 0 -> dp(24f * sideStyle.roundness / 100f)
                prefs.keyRadius.getValue() == 4 -> dp(11f)
                else -> dp(prefs.keyRadius.getValue().toFloat())
            }.toFloat()
            val fill = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = radius
                setColor(color)
            }
            // Inset the complete face once so the outer gutter shows only the keyboard backdrop.
            val face = theme.glassKeySurface(fill, radius, dp(1f))
            val glassFill = if (active) 235 else 120
            val surface = sideStyle.decorate(context, face, glassFill)
            return android.graphics.drawable.InsetDrawable(surface, sideGap, verticalGap, sideGap, verticalGap)
        }
        val surface = shadowedKeyBackgroundDrawable(
            color,
            theme.keyShadowColor,
            when {
                sideStyle.roundness > 0 -> dp(24f * sideStyle.roundness / 100f)
                theme.iceKeyboardPalette() != null && prefs.keyRadius.getValue() == 4 -> dp(8f)
                else -> dp(prefs.keyRadius.getValue().toFloat())
            }.toFloat(),
            dp(1f),
            dp((if (landscape) prefs.keyHorizontalMarginLandscape else prefs.keyHorizontalMargin).getValue().toFloat()),
            verticalGap,
        )
        return sideStyle.decorate(context, surface)
    }

    private fun addChild(view: View) {
        addView(view)
        gestures.attachSwipe(view)
    }

    /** B: move to the adjacent split, clamped, and ask the keyboard to republish optimistically. */
    private fun moveSegmentation(delta: Int) {
        if (segments.size <= 1) return
        val next = (selectedSegment + delta).coerceIn(0, segments.lastIndex)
        if (next == selectedSegment) return
        selectedSegment = next
        onSegmentationSwipe?.invoke(delta)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        columnMode == HandleMode.OFF || super.dispatchTouchEvent(event)

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean =
        gestures.intercept(ev) || super.onInterceptTouchEvent(ev)

    override fun onTouchEvent(ev: MotionEvent): Boolean =
        gestures.touch(ev) || super.onTouchEvent(ev)

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
