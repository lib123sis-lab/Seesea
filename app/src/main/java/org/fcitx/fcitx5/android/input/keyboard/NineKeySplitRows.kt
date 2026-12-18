/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import android.graphics.drawable.Drawable
import android.widget.LinearLayout.LayoutParams

/** View factory for the rail's selectable segmentation and literal hints. */
internal class NineKeySplitRows(
    private val context: Context,
    private val theme: Theme,
    private val gestures: NineKeySideGestures,
    private val slotBackground: (Int) -> Drawable,
    private val setActiveLabel: (TextView) -> Unit,
    private val commitAll: () -> Unit,
    private val select: (String, Int) -> Unit,
    private val showAllSplits: (View, NineKeySideSegmentation?) -> Unit,
) {
    private companion object {
        private const val ACTIVE_BG_MS = 150L
    }

    private fun dp(value: Float): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun counterItem(text: String): TextView {
        val view = baseItem(text, 11f)
        view.gravity = Gravity.CENTER
        view.alpha = 0.85f
        view.contentDescription = "整串上屏"
        view.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(26f)).apply {
            topMargin = dp(1f)
            bottomMargin = dp(1f)
        }
        view.setOnClickListener { commitAll() }
        return view
    }

    /** 顶部「按下的键」提示行（`gai`）：不可点、不参与切分选择，只用来回答「我在打什么」。 */
    fun hintItem(text: String): TextView {
        val view = baseItem(text, 11f)
        view.gravity = Gravity.CENTER
        view.alpha = 0.9f
        view.contentDescription = "当前按下的键：$text"
        view.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(24f)).apply {
            topMargin = dp(1f)
            bottomMargin = dp(1f)
        }
        return view
    }

    fun moreItem(total: Int): TextView {
        val view = baseItem("更多 $total", 11f)
        view.alpha = 0.8f
        view.contentDescription = "查看更多切分，共 $total 条"
        view.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(26f)).apply {
            topMargin = dp(1f)
            bottomMargin = dp(1f)
        }
        view.setOnClickListener {
            val anchor = view
            showAllSplits(anchor, null)
        }
        return view
    }

    /**
     * L2 + C + D: one split row. The active row is highlighted and hides the candidate-count
     * badge; other rows show a compact `·n`/`9+` badge (≤2 characters) right-aligned at 9sp.
     */
    fun segmentRow(
        row: NineKeySideSegmentation,
        displayIndex: Int,
        active: Boolean,
    ): View {
        val holder = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), 0, dp(2f), 0)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(40f)).apply {
                topMargin = dp(1f)
                bottomMargin = dp(1f)
            }
        }
        val label = TextView(context).apply {
            text = row.word ?: row.text
            textSize = fontSizeFor(row.syllables)
            setTextColor(if (active) theme.accentKeyTextColor else theme.altKeyTextColor)
            typeface = Typeface.DEFAULT
            KeyboardTypeface.apply(this)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        }
        holder.addView(label)
        if (active) {
            setActiveLabel(label)
            holder.background = slotBackground(theme.accentKeyBackgroundColor)
            holder.alpha = 0.7f
            holder.animate().alpha(1f).setDuration(ACTIVE_BG_MS).start()
        } else {
            holder.alpha = 1f
            holder.background = null
        }
        holder.setOnClickListener {
            select(row.initials, displayIndex)
        }
        holder.setOnLongClickListener {
            showAllSplits(holder, row)
            true
        }
        val approx = if (row.candidateCount > 0) "，约 ${row.candidateCount} 个候选" else ""
        val locked = if (row.locked) "，已锁定" else ""
        holder.contentDescription = "切分：${row.text}$approx$locked"
        gestures.attachSwipe(holder, segmentSwipe = true)
        return holder
    }

    private fun fontSizeFor(syllables: Int): Float = when {
        syllables <= 2 -> 13f
        syllables <= 4 -> 12f
        else -> 11f
    }

    fun baseItem(text: String, size: Float, fitHint: Boolean = false): TextView =
        (if (fitHint) AutoScaleTextView(context).apply {
            scaleMode = AutoScaleTextView.Mode.Proportional
        } else TextView(context)).apply {
        this.text = text
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(theme.altKeyTextColor)
        typeface = Typeface.DEFAULT
        KeyboardTypeface.apply(this)
        val inset = dp(if (fitHint) 2f else 6f)
        setPadding(inset, 0, inset, 0)
        minimumHeight = dp(40f)
        background = null
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(1f)
            bottomMargin = dp(1f)
        }
    }
}
