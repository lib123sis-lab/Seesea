/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.SpannedString
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.DynamicDrawableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.text.buildSpannedString
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import timber.log.Timber

open class PreeditUi(
    override val ctx: Context,
    private val theme: Theme,
    private val setupTextView: (TextView.() -> Unit)? = null
) : Ui {

    class CursorSpan(ctx: Context, @ColorInt color: Int, metrics: Paint.FontMetricsInt) :
        DynamicDrawableSpan() {
        private val drawable = ShapeDrawable(RectShape()).apply {
            paint.color = color
            setBounds(0, metrics.ascent, ctx.dp(1), metrics.bottom)
        }

        override fun getDrawable() = drawable
    }

    private fun cursorSpan() = run {
        CursorSpan(ctx, theme.barInk, upView.paint.fontMetricsInt)
    }

    private fun createTextView() = textView {
        themeText(theme) { it.barInk }
        textSize = 16f
        // G72/G80: the preview row never wraps. libime separates syllables with spaces, so a long
        // nine-key run used to wrap into two/three lines; the row is laid out `above(keyboardView)`
        // with `wrap_content`, so the extra lines pushed the IME window (and the row) up over the
        // host app and the candidate bar. One line + END ellipsis keeps the row's height constant.
        // This also applies to the 26-key strip, whose preedit is a single short word: its visible
        // content is unchanged and it merely stops growing past one line.
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        // 用户反馈 ⑤：preedit 每个音节是可点 span；点空白处 = 退出高亮。
        movementMethod = LinkMovementMethod.getInstance()
        highlightColor = Color.TRANSPARENT
        setOnClickListener { NineKeySyllableEditor.clear() }
        // 用户反馈 ②：部分 ROM 的 IME 窗口里 LinkMovementMethod 收不到 span 点击（点音节无反应），
        // 这里直接按 Layout 把触点换算成字符 offset → 音节索引，命中后自己 toggle。
        setOnTouchListener { v, event ->
            val tv = v as TextView
            // 触摸完全由这里接管（DOWN/UP 都消费），避免 LinkMovementMethod 与这里双触发。
            if (event.actionMasked == MotionEvent.ACTION_DOWN) return@setOnTouchListener true
            if (event.actionMasked != MotionEvent.ACTION_UP) return@setOnTouchListener true
            // r18：条带并入 IME 可触摸区后，触摸直接进到子视图，这里留同一条定位日志。
            Timber.d("ninekey preedit tap raw=(%.1f,%.1f) via=child", event.rawX, event.rawY)
            tapSyllable(tv, event.x, event.y)
        }
        setupTextView?.invoke(this)
        org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface.apply(this)
    }

    /** 触摸命中：把 view 局部坐标换算成音节索引并 toggle；返回是否消费。 */
    private fun tapSyllable(tv: TextView, localX: Float, localY: Float): Boolean {
        val text = tv.text ?: return false
        val count = text.count { it == ' ' } + 1
        // 用户反馈 r20：单音节（如 `ge`）也要能进入编辑态 —— 之前 count<2 直接 return，
        // 条带上的点击因此什么都没有发生。九键在线时 1 个音节也允许高亮（索引 0）。
        Timber.d(
            "ninekey syllable tap state installed=%b count=%d text=%s",
            NineKeySyllableEditor.installed, count, text
        )
        if (!NineKeySyllableEditor.installed) return false
        val layout = tv.layout ?: return false
        if (layout.lineCount <= 0) return false
        val x = localX - tv.totalPaddingLeft + tv.scrollX
        val y = localY - tv.totalPaddingTop + tv.scrollY
        if (x < 0f || y < 0f) return false
        val line = layout.getLineForVertical(y.toInt()).coerceIn(0, layout.lineCount - 1)
        // 点在这一行最后一个字之后 = 空白处，按「取消高亮」处理。
        if (x > layout.getLineRight(line)) {
            NineKeySyllableEditor.clear()
            return true
        }
        val offset = layout.getOffsetForHorizontal(line, x).coerceIn(0, text.length)
        var index = 0
        for (i in 0 until offset) if (text[i] == ' ') index++
        Timber.d("ninekey syllable tap offset=%d index=%d count=%d", offset, index, count)
        NineKeySyllableEditor.toggle(index, count)
        tv.isPressed = false
        return true
    }

    /**
     * 兜底命中转发：preedit 行若被父容器/候选条挡在外面收不到子视图触摸（用户反馈 ②），
     * [org.fcitx.fcitx5.android.input.InputView] 用屏幕坐标直接调这里。
     */
    fun handleTap(rawX: Float, rawY: Float): Boolean {
        // 条带根视图铺满键盘宽度，upView 是其中的 wrap_content 文本；命中区域按 root 判定，
        // 文本局部坐标再减 upView 原点（点在本行最后一个字右侧 = 取消高亮）。
        val rootLoc = IntArray(2)
        root.getLocationOnScreen(rootLoc)
        val viewLoc = IntArray(2)
        upView.getLocationOnScreen(viewLoc)
        Timber.d(
            "ninekey preedit tap raw=(%.1f,%.1f) view=[%d,%d] size=%dx%d root=[%d,%d] rootSize=%dx%d",
            rawX, rawY, viewLoc[0], viewLoc[1], upView.width, upView.height,
            rootLoc[0], rootLoc[1], root.width, root.height
        )
        // Both screen origins already include the strip's translation and scale pivot.
        // The text layout, unlike the forwarded raw tap, still uses unscaled local pixels.
        val sx = root.scaleX
        val sy = root.scaleY
        if (sx <= 0f || sy <= 0f || rawX < rootLoc[0] || rawY < rootLoc[1] ||
            rawX > rootLoc[0] + root.width * sx || rawY > rootLoc[1] + root.height * sy
        ) return false
        return tapSyllable(upView, (rawX - viewLoc[0]) / sx, (rawY - viewLoc[1]) / sy)
    }

    private val upView = createTextView()

    // Keep the nine-key syllable spans clickable when the translation row mirrors them.
    internal val translationPreedit: CharSequence
        get() = if (upView.visibility == View.VISIBLE) upView.text else ""

    private val downView = createTextView()

    var visible = false
        private set

    override val root: View = verticalLayout {
        add(upView, lParams())
        add(downView, lParams())
    }

    private fun updateTextView(view: TextView, str: CharSequence, visible: Boolean) {
        view.text = str
        view.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private var latestPanel: FcitxEvent.InputPanelEvent.Data? = null

    /**
     * G72/G80: keeps the row inside the IME window. Its bottom is the keyboard top, so a row
     * taller than that band has a negative top edge; [PreeditStripGeometry.fit] caps the height
     * (and therefore the top edge) instead of letting the row paint over the app/candidate bar.
     */
    private val clampRowIntoWindow =
        View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val parent = root.parent as? View ?: return@OnLayoutChangeListener
            if (bottom <= top) return@OnLayoutChangeListener
            val rowHeight = bottom - top
            val keyboardTop = bottom.coerceIn(0, parent.height)
            val fitted = PreeditStripGeometry.fit(rowHeight, keyboardTop)
            if (fitted.height != rowHeight) {
                root.post {
                    if (root.isAttachedToWindow && root.height != fitted.height) {
                        root.layoutParams = root.layoutParams.apply { height = fitted.height }
                    }
                }
            }
        }

    init {
        theme.bind(this) { ui, _ -> ui.latestPanel?.let { ui.update(it) } }
        root.addOnLayoutChangeListener(clampRowIntoWindow)
    }

    /**
     * Keyboard-owned preedit (nine-key syllables, e.g. "ni hao"): it replaces the engine string
     * while the digit run is active, because the engine preedit stays empty until a word exists.
     */
    private var latestLocal: CharSequence? = null

    private var nineKeyStripStyle = false

    /**
     * 用户反馈（r18）：九键本地音节串回到候选条上方的独立条带，样式与 26 键区分——
     * 次要文字色 + 下划线 + 17sp；26 键路径保持原样式（keyTextColor/16sp/无下划线）。
     */
    internal fun applyNineKeyStripStyle(enabled: Boolean) {
        if (enabled == nineKeyStripStyle) return
        nineKeyStripStyle = enabled
        upView.setTextColor(theme.barInk)
        upView.textSize = if (enabled) 17f else 16f
        upView.paintFlags = if (enabled) {
            upView.paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        } else {
            upView.paintFlags and android.graphics.Paint.UNDERLINE_TEXT_FLAG.inv()
        }
    }

    /** 用户反馈 ②：候选条左侧空间有限，超宽时省略，不能把候选全挤出去。 */
    fun setMaxWidth(px: Int) {
        upView.maxWidth = px
        downView.maxWidth = px
    }

    fun updateLocal(text: CharSequence) {
        latestLocal = text
        renderLocal(text)
    }

    private fun renderLocal(text: CharSequence) {
        val show = text.isNotEmpty()
        latestPanel = null
        visible = show
        val syllables = if (NineKeySyllableEditor.installed) countSyllables(text) else 0
        // 用户反馈 r20：单音节（如 `ge`）也画成可点 span —— 否则点上去只有高亮状态、
        // 没有底衬，看起来「没反应」。26 键（installed=false）仍是普通文本。
        if (syllables >= 1) {
            updateTextView(upView, syllableSpans(text, syllables), show)
        } else {
            updateTextView(upView, text, show)
        }
        updateTextView(downView, "", false)
    }

    /** 用户反馈 ⑤：高亮索引变了就按同一份 preedit 重绘，不靠像素坐标。 */
    fun refreshSyllableHighlight() {
        latestLocal?.let { renderLocal(it) }
    }

    private fun countSyllables(text: CharSequence): Int = text.count { it == ' ' } + 1

    private fun syllableSpans(text: CharSequence, count: Int): CharSequence {
        val str = text.toString()
        val spannable = SpannableString(str)
        val radius = ctx.dp(6).toFloat()
        val pad = ctx.dp(4).toFloat()
        var start = 0
        var index = 0
        while (index < count && start <= str.length) {
            val end = str.indexOf(' ', start).let { if (it < 0) str.length else it }
            if (end > start) {
                val from = start
                spannable.setSpan(
                    SyllableTapSpan(index) { NineKeySyllableEditor.toggle(it, count) },
                    from, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                if (index == NineKeySyllableEditor.activeIndex) {
                    spannable.setSpan(
                        RoundedBackgroundSpan(theme.keyPressHighlightColor, radius, pad),
                        from, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
            if (end >= str.length) break
            start = end + 1
            index++
        }
        return spannable
    }

    /** [updateLocal] 的标红版本：键盘侧的九键 preedit 也能吃到同一套错字区间。 */
    fun updateLocalMarked(text: CharSequence, markRanges: List<IntRange>, @ColorInt color: Int) {
        updateLocal(marked(text, markRanges, color))
    }

    private fun marked(text: CharSequence, ranges: List<IntRange>, @ColorInt color: Int): CharSequence {
        if (ranges.isEmpty()) return text
        val out = SpannableString(text)
        for (range in ranges) {
            val start = range.first.coerceIn(0, out.length)
            val end = (range.last + 1).coerceIn(start, out.length)
            if (start < end) {
                out.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return out
    }

    /**
     * 26 键拼写建议的「真·标红」：把错字区间直接画进 preedit 文本。
     *
     * 组件本身是 [TextView]（见 [updateTextView]），`TextView.text` 接受任意 [CharSequence]，
     * 因此 [SpannableString] + [ForegroundColorSpan] 可以直接生效 —— 不支持样式时才降级回
     * 候选栏的 ✎ chip（调用方负责保留那条路径）。
     */
    fun update(
        inputPanel: FcitxEvent.InputPanelEvent.Data,
        markRanges: List<IntRange> = emptyList(),
        @ColorInt markColor: Int = 0,
    ) {
        latestPanel = inputPanel
        val activeBkg = theme.genericActiveBackgroundColor
        val preeditString: CharSequence = if (markRanges.isEmpty()) {
            inputPanel.preedit.toSpannedString(activeBkg)
        } else {
            marked(inputPanel.preedit.toSpannedString(activeBkg), markRanges, markColor)
        }
        val upString: CharSequence
        val upCursor: Int
        if (inputPanel.auxUp.isEmpty()) {
            upString = preeditString
            upCursor = inputPanel.preedit.cursor
        } else {
            upString = buildSpannedString {
                append(inputPanel.auxUp.toSpannedString(activeBkg))
                append(preeditString)
            }
            upCursor = inputPanel.preedit.cursor.let {
                if (it < 0) it
                else inputPanel.auxUp.length + it
            }
        }
        val downString = inputPanel.auxDown.toSpannedString(activeBkg)
        val hasUp = upString.isNotEmpty()
        val hasDown = downString.isNotEmpty()
        visible = hasUp || hasDown
        if (!visible) {
            updateTextView(upView, "", false)
            updateTextView(downView, "", false)
            return
        }
        val upStringWithCursor = if (upCursor < 0 || upCursor == upString.length) {
            upString
        } else buildSpannedString {
            if (upCursor > 0) append(upString, 0, upCursor)
            append('|')
            setSpan(cursorSpan(), upCursor, upCursor + 1, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
            append(upString, upCursor, upString.length)
        }
        updateTextView(upView, upStringWithCursor, hasUp)
        updateTextView(downView, downString, hasDown)
    }
}

/**
 * 用户反馈 ⑤：preedit 里的一个音节，点一下 = 进入/切换该音节的编辑态。
 */
private class SyllableTapSpan(
    private val index: Int,
    private val onTap: (Int) -> Unit,
) : ClickableSpan() {
    override fun onClick(widget: View) {
        onTap(index)
    }

    override fun updateDrawState(ds: TextPaint) {
        // 保留主题文字色，不给可点音节加下划线/链接色。
        ds.isUnderlineText = false
    }
}

/**
 * 用户反馈 ⑤：被选中音节的浅色圆角底（主题 keyPressHighlightColor）。
 */
private class RoundedBackgroundSpan(
    @ColorInt color: Int,
    private val radius: Float,
    private val pad: Float,
) : ReplacementSpan() {
    private val background = Paint().apply {
        isAntiAlias = true
        this.color = color
    }

    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int = (paint.measureText(text, start, end) + pad * 2).toInt()

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val width = paint.measureText(text, start, end)
        canvas.drawRoundRect(
            x, top + pad / 2, x + width + pad * 2, bottom - pad / 2, radius, radius, background
        )
        canvas.drawText(text, start, end, x + pad, y.toFloat(), paint)
    }
}
