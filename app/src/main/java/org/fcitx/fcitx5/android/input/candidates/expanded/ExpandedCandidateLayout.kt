/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.fcitx.fcitx5.android.data.theme.panelBackground
import android.graphics.Typeface
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs

import org.fcitx.fcitx5.android.data.theme.*
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.BackspaceKey
import org.fcitx.fcitx5.android.input.keyboard.BaseKeyboard
import org.fcitx.fcitx5.android.input.keyboard.ImageKeyView
import org.fcitx.fcitx5.android.input.keyboard.ImageLayoutSwitchKey
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.ReturnKey
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.bottomToTopOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.rightToLeftOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.constraintlayout.topToBottomOf
import splitties.views.dsl.core.add
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.imageResource

@SuppressLint("ViewConstructor")
class ExpandedCandidateLayout(context: Context, theme: Theme) : ConstraintLayout(context) {

    /** D-07：展开窗左列（替代音节）宽度；右侧网格相应让位，右区仍是候选。 */
    private val syllableColumnWidthDp = 56f

    class Keyboard(context: Context, theme: Theme, val compact: Boolean = false) :
        BaseKeyboard(context, theme, if (compact) CompactLayout else Layout) {
        companion object {
            const val UpBtnLabel = "U"
            const val DownBtnLabel = "D"
            /** M-32：右列顶部「收起」，回到主键盘而不是退出输入法。 */
            const val CollapseBtnLabel = "C"

            const val UpBtnId = 0xff55
            const val DownBtnId = 0xff56
            const val CollapseBtnId = 0xff57

            val Layout: List<List<KeyDef>> = listOf(
                listOf(
                    ImageLayoutSwitchKey(
                        R.drawable.ic_baseline_keyboard_24,
                        to = CollapseBtnLabel,
                        percentWidth = 1f,
                        variant = KeyDef.Appearance.Variant.Alternative,
                        viewId = CollapseBtnId
                    )
                ),
                listOf(
                    ImageLayoutSwitchKey(
                        R.drawable.ic_baseline_arrow_upward_24,
                        to = UpBtnLabel,
                        percentWidth = 1f,
                        variant = KeyDef.Appearance.Variant.Alternative,
                        viewId = UpBtnId
                    )
                ),
                listOf(
                    ImageLayoutSwitchKey(
                        R.drawable.ic_baseline_arrow_downward_24,
                        to = DownBtnLabel,
                        percentWidth = 1f,
                        variant = KeyDef.Appearance.Variant.Alternative,
                        viewId = DownBtnId
                    )
                ),
                listOf(BackspaceKey(percentWidth = 1f, KeyDef.Appearance.Variant.Alternative)),
                listOf(ReturnKey(percentWidth = 1f))
            )
            val CompactLayout = listOf(Layout.first(), Layout[3],
                listOf(ReturnKey(percentWidth = 1f, sendOnTap = true)))
        }

        val collapse: ImageKeyView by lazy { findViewById(CollapseBtnId) }
        val pageUpBtn: ImageKeyView by lazy { findViewById(UpBtnId) }
        val pageDnBtn: ImageKeyView by lazy { findViewById(DownBtnId) }
        val backspace: ImageKeyView by lazy { findViewById(R.id.button_backspace) }
        val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

        override fun onReturnDrawableUpdate(returnDrawable: Int) {
            `return`.img.imageResource = if (compact) R.drawable.ic_baseline_send_24 else returnDrawable
            if (compact) `return`.contentDescription = context.getString(R.string.key_a11y_send)
        }
    }

    private val keyBorder by ThemeManager.prefs.keyBorder

    /** v5.1 A3: colour captured at construction (class body methods cannot see the ctor param). */
    private val segmentTextColor = theme.candidateTextColor

    /** M-32：左列「单字」开关配色，同样在构造时捕获（类体方法看不到 ctor 参数）。 */
    private val accentKeyBackgroundColor = theme.accentKeyBackgroundColor
    private val accentKeyTextColor = theme.accentKeyTextColor
    private val dividerColor = theme.dividerColor

    /** L3: small header above the grid: preedit plus the winning split. */
    val header = TextView(context).apply {
        textSize = 13f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(theme.candidateTextColor)
        alpha = 1f
        visibility = GONE
        setPadding(dp(4f).toInt(), dp(2f).toInt(), dp(4f).toInt(), dp(2f).toInt())
    }

    var onHeaderClick: (() -> Unit)? = null

    fun showHeader(text: String, description: String? = null) {
        header.text = text
        header.contentDescription = description ?: text
        header.visibility = VISIBLE
    }

    fun hideHeader() {
        header.setOnClickListener { onHeaderClick?.invoke() }
        header.layoutParams = header.layoutParams?.apply { height = 0 }
        header.visibility = GONE
        header.movementMethod = null
        header.isClickable = false
        // 表头没了，左列（替代音节）也必须一起收掉，否则会留下一条没有上下文的窄列。
        hideSyllableAlternatives()
    }

    /**
     * D-07：展开窗**左列**——当前音节的替代音节。
     *
     * 只有 26 键、且 preedit 能被切成两段以上时才显示；点一项由调用方做会话/版本校验后
     * **真的改段**（替换焦点段的拼音串），绝不提交。可见时网格自动右移，右区仍是候选。
     */
    val leftColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = GONE
        setPadding(
            dp(4f).toInt(), dp(2f).toInt(),
            dp(4f).toInt(), dp(2f).toInt(),
        )
    }

    private val leftColumnScroll = ScrollView(context).apply {
        isFillViewport = true
        visibility = GONE
        addView(
            leftColumn,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
    }

    /** 主题绑定前 `candidateTextColor` 可能是全透明，左列用它兜底保证可读。 */
    private fun readableSegmentColor(): Int =
        if (segmentTextColor == 0 || segmentTextColor == android.graphics.Color.TRANSPARENT)
            0xFF000000.toInt() else segmentTextColor

    /** M-32：「单字」开关，钉在左列底部；只改主网格，不改组合/分段焦点。 */
    var onSingleCharFilterClick: (() -> Unit)? = null

    private val filterButton = TextView(context).apply {
        visibility = GONE
        // 复用既有候选分组文案：中文「单字」、繁体「單字」、英文 Character。
        text = context.getString(R.string.i18n_input_candidate_group_single)
        textSize = 12f
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        contentDescription = text
        minHeight = dp(26f).toInt()
        setPadding(dp(2f).toInt(), 0, dp(2f).toInt(), 0)
        setOnClickListener { onSingleCharFilterClick?.invoke() }
    }

    /** @param active true 时高亮；颜色来自当前主题，避免玻璃背景下看不清。 */
    fun setSingleCharFilterActive(active: Boolean) {
        val activeBackground = accentKeyBackgroundColor
        val activeForeground = accentKeyTextColor
        filterButton.background = GradientDrawable().apply {
            cornerRadius = dp(8f)
            setColor(if (active) activeBackground else Color.TRANSPARENT)
            if (!active) setStroke(dp(1f).toInt(), dividerColor)
        }
        filterButton.setTextColor(
            if (active && activeForeground != 0 && activeForeground != Color.TRANSPARENT) {
                activeForeground
            } else {
                readableSegmentColor()
            }
        )
        filterButton.alpha = if (active) 1f else 0.75f
        filterButton.isSelected = active
    }

    /**
     * @param items 第一个应是当前焦点段的读音，其后是可替换的音节（来自 [org.fcitx.fcitx5.android.input.preedit.SyllableAlternatives]）。
     * @param current 高亮项。
     * @param onPick 收到被点的音节字符串本身。
     */
    fun showSyllableAlternatives(items: List<String>, current: String?, onPick: (String) -> Unit) {
        if (items.isEmpty()) {
            hideSyllableAlternatives()
            return
        }
        leftColumn.visibility = VISIBLE
        val focusedColor = readableSegmentColor()
        val dimColor = androidx.core.graphics.ColorUtils.setAlphaComponent(focusedColor, 0x8A)
        leftColumn.removeAllViews()
        items.forEach { syllable ->
            val isCurrent = syllable == current
            val item = TextView(context).apply {
                text = syllable
                textSize = 13f
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this, 10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP
                )
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(if (isCurrent) focusedColor else dimColor)
                typeface = if (isCurrent) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                isClickable = true
                minHeight = dp(24f).toInt()
                setPadding(
                    dp(2f).toInt(), dp(2f).toInt(),
                    dp(2f).toInt(), dp(2f).toInt(),
                )
                setOnClickListener { onPick(syllable) }
            }
            leftColumn.addView(
                item,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        leftColumnScroll.visibility = VISIBLE
        filterButton.visibility = VISIBLE
        requestLayout()
    }

    fun hideSyllableAlternatives() {
        leftColumnScroll.visibility = GONE
        filterButton.visibility = GONE
        leftColumn.removeAllViews()
    }

    /**
     * v5.1 A3: render the preedit as clickable syllable chips. The focused segment is drawn in
     * the normal text colour, the others are dimmed; tapping a chip selects that segment.
     */
    fun showSegments(
        preedit: String,
        segments: List<IntRange>,
        focusedIndex: Int,
        onClick: (Int) -> Unit,
    ) {
        // The theme palette may not be bound when this layout is constructed, leaving the
        // captured colour transparent; fall back to opaque black so the chips stay readable.
        val focusedColor = if (segmentTextColor == 0 || segmentTextColor == android.graphics.Color.TRANSPARENT)
            0xFF000000.toInt() else segmentTextColor
        val dimColor = androidx.core.graphics.ColorUtils.setAlphaComponent(focusedColor, 0x8A)
        val builder = SpannableStringBuilder()
        segments.forEachIndexed { index, span ->
            if (span.first < 0 || span.last >= preedit.length) return@forEachIndexed
            val start = builder.length
            builder.append(preedit.substring(span.first, span.last + 1))
            val label = if (index == focusedIndex) focusedColor else dimColor
            builder.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) = onClick(index)
                    override fun updateDrawState(ds: TextPaint) {
                        ds.isUnderlineText = false
                        ds.color = label
                        ds.typeface = if (index == focusedIndex)
                            Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    }
                },
                start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            if (index != segments.lastIndex) builder.append(" ")
        }
        header.text = builder
        header.movementMethod = LinkMovementMethod.getInstance()
        // The plain header collapses the window on tap; a segmented header must keep the window
        // open and only move the focus, so the view-level click listener is disabled here.
        header.isClickable = false
        header.setOnClickListener(null)
        if (header.minimumHeight == 0) header.minimumHeight = dp(20f).toInt()
        header.alpha = 1f
        // The grid was measured while the header was GONE, so give it an explicit height;
        // relying on wrap_content here measures to zero inside this ConstraintLayout.
        header.layoutParams = (header.layoutParams ?: ConstraintLayout.LayoutParams(
            ConstraintLayout.LayoutParams.MATCH_CONSTRAINT,
            dp(20f).toInt(),
        )).apply { height = dp(20f).toInt() }
        header.visibility = VISIBLE
        header.requestLayout()
        // A child becoming visible does not always invalidate a ConstraintLayout whose size was
        // measured while it was GONE; force the whole grid to re-measure so the header gets height.
        requestLayout()
        (parent as? View)?.requestLayout()
    }

    val recyclerView = recyclerView {
        isVerticalScrollBarEnabled = false
    }

    private var minimumRowHeight = resolveRowHeight(NineKeyPrefs.expandedDensity(context))
    internal var densityRowHeightPx = minimumRowHeight
        private set

    private fun fitRows(height: Int) {
        val rows = (height / minimumRowHeight).coerceAtLeast(1)
        val next = (height / rows).coerceAtLeast(minimumRowHeight)
        if (densityRowHeightPx == next) return
        densityRowHeightPx = next
        for (index in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(index)
            child.layoutParams = child.layoutParams.apply { this.height = next }
        }
    }

    private fun resolveRowHeight(density: NineKeyPrefs.ExpandedDensity): Int =
        ExpandedCandidateLayoutLogic.rowHeightPx(
            density.rowHeightDp,
            resources.displayMetrics.density,
        ).coerceAtLeast(CandidateTypography.expandedContentHeight(context))

    /** A1（m01600）：九键分段表头，key 是 adapter position。 */
    private var sectionDecoration: SectionLabelDecoration? = null

    private val labelColor = theme.candidateTextColor

    private val densityAttachListener = object : RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) {
            if (densityRowHeightPx > 0) {
                view.layoutParams = (view.layoutParams as? RecyclerView.LayoutParams)
                    ?.apply { height = densityRowHeightPx }
                    ?: RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        densityRowHeightPx
                    )
            }
        }

        override fun onChildViewDetachedFromWindow(view: View) = Unit
    }

    /** The same span units are used for both keyboards, including after reattachment. */
    internal fun applyDensity(density: NineKeyPrefs.ExpandedDensity) {
        val portrait =
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val targetColumns = if (portrait) {
            CandidateGrid.WORD_UNITS
        } else {
            maxOf(CandidateGrid.WORD_UNITS, ExpandedCandidateLayoutLogic.columns(density) * CandidateGrid.MIN_WORD_UNITS)
        }
        (recyclerView.layoutManager as? GridLayoutManager)?.apply {
            if (spanCount != targetColumns) {
                spanCount = targetColumns
                spanSizeLookup?.invalidateSpanIndexCache()
            }
        }
        minimumRowHeight = resolveRowHeight(density)
        fitRows(recyclerView.height)
        recyclerView.removeOnChildAttachStateChangeListener(densityAttachListener)
        recyclerView.addOnChildAttachStateChangeListener(densityAttachListener)
        recyclerView.requestLayout()
    }

    private val railTheme = theme
    val pageUpBtn get() = if (embeddedKeyboard.compact) null else embeddedKeyboard.pageUpBtn
    val pageDnBtn get() = if (embeddedKeyboard.compact) null else embeddedKeyboard.pageDnBtn
    var embeddedKeyboard = Keyboard(context, theme, compact = !org.fcitx.fcitx5.android.data.prefs.AppPrefs
        .getInstance().internal.nineKeyKeyboard.getValue())
        private set

    // A cached expanded window may outlive a keyboard switch. Rebuild the actual
    // rows so hit testing uses the same number of rows as the vertical chain.
    fun configureRail(compact: Boolean) {
        val old = embeddedKeyboard
        if (old.compact == compact) return
        val position = indexOfChild(old)
        val params = old.layoutParams
        old.keyActionListener = null
        removeView(old)
        embeddedKeyboard = Keyboard(context, railTheme, compact).apply {
            id = old.id
            collapse.contentDescription = context.getString(R.string.hide_candidates_list)
        }
        addView(embeddedKeyboard, position, params)
    }

    init {
        id = R.id.expanded_candidate_view
        recyclerView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) fitRows(bottom - top)
        }
        if (!keyBorder) {
            panelBackground(theme) { it.barColor }
        }

        add(header, lParams {
            topOfParent()
            leftOfParent()
            rightToLeftOf(embeddedKeyboard)
        })
        header.setOnClickListener { onHeaderClick?.invoke() }
        // D-07：左列（替代音节）。默认 GONE，ConstraintLayout 会把它收成父容器左边缘上的一个点，
        // 所以 26 键没有分段时网格位置与改动前一致。
        val syllableColumnWidthPx =
            (syllableColumnWidthDp * context.resources.displayMetrics.density).toInt()
        add(leftColumnScroll, lParams {
            topToBottomOf(header)
            leftOfParent()
            bottomToTopOf(filterButton)
            width = syllableColumnWidthPx
        })
        // M-32：左列底部的「单字」筛选只作用于右侧主网格。
        add(filterButton, lParams {
            width = syllableColumnWidthPx
            height = dp(26f).toInt()
            leftOfParent()
            bottomOfParent()
        })
        add(recyclerView, lParams {
            topToBottomOf(header)
            leftToRightOf(leftColumnScroll)
            rightToLeftOf(embeddedKeyboard)
            bottomOfParent()
        })
        add(embeddedKeyboard, lParams {
            matchConstraintPercentWidth = 0.15f
            topToBottomOf(header)
            leftToRightOf(recyclerView)
            rightOfParent()
            bottomOfParent()
        })
        embeddedKeyboard.collapse.contentDescription =
            context.getString(R.string.hide_candidates_list)
        setSingleCharFilterActive(false)
    }

    /**
     * A1（m01600）：九键分段头。位置对应 paged adapter 的本地词段首，视觉沿用
     * [CandidateGroupLabelDecoration] 的字体/颜色/偏移，保证与 26 键分组标签一致。
     */
    fun showSectionLabels(labels: List<Pair<Int, String>>) {
        if (labels.isEmpty()) {
            hideSectionLabels()
            return
        }
        val decoration = sectionDecoration ?: SectionLabelDecoration(
            context,
            labelColor,
        ).also {
            recyclerView.addItemDecoration(it)
            sectionDecoration = it
        }
        decoration.labels = labels.toMap()
        recyclerView.invalidateItemDecorations()
    }

    fun hideSectionLabels() {
        sectionDecoration?.labels = emptyMap()
        recyclerView.invalidateItemDecorations()
    }

    fun resetPosition() {
        recyclerView.scrollToPosition(0)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyDensity(NineKeyPrefs.expandedDensity(context))
    }
}

/**
 * A1（m01600）：九键分段头。按 adapter position 画一行小标签，字体/颜色/缩进与
 * [CandidateGroupLabelDecoration] 保持一致，避免九键和 26 键的展开窗出现两套视觉。
 */
private class SectionLabelDecoration(
    private val context: Context,
    labelColor: Int,
) : RecyclerView.ItemDecoration() {

    var labels: Map<Int, String> = emptyMap()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = context.dp(10).toFloat()
        color = labelColor
        alpha = 180
    }

    private val labelHeight = context.dp(14)

    override fun getItemOffsets(
        outRect: android.graphics.Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        val position = parent.getChildAdapterPosition(view)
        outRect.top = if (position >= 0 && labels.containsKey(position)) labelHeight else 0
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            val position = parent.getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION) continue
            val label = labels[position] ?: continue
            c.drawText(
                label,
                child.left + context.dp(4).toFloat(),
                child.top - context.dp(3).toFloat(),
                paint
            )
        }
    }
}