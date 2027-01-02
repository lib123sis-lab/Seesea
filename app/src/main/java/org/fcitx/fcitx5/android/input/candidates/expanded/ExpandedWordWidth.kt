/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import android.content.Context
import android.text.Layout
import android.util.LruCache
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface
import org.fcitx.fcitx5.android.design.DesignTokens
import splitties.dimensions.dp
import kotlin.math.ceil

/** One paint per layout, not one TextView or paging snapshot per span lookup. */
internal class ExpandedWordWidth(context: Context) {
    private val paint = TextView(context).also {
        CandidateTypography.apply(it)
        KeyboardTypeface.apply(it)
    }.paint
    private val padding = 2 * context.dp(CandidateTypography.WORD_INSET_DP) + context.dp(DesignTokens.Size.divider)
    private val widths = LruCache<String, Int>(256)

    fun span(text: String, manager: RecyclerView.LayoutManager, columns: Int, extra: Int = 0): Int {
        val width = widths.get(text) ?: (ceil(Layout.getDesiredWidth(text, paint)).toInt() + padding)
            .also { widths.put(text, it) }
        return CandidateGrid.packedSpan(width + extra,
            manager.width - manager.paddingLeft - manager.paddingRight, columns)
    }
}

/** A normal cell still receives the keyboard gesture path. Only overflow owns horizontal drags. */
internal fun CandidateItemUi.enableWordScrolling() {
    val surface = root
    val label = text
    surface.removeView(label)
    label.isSingleLine = true
    label.setHorizontallyScrolling(false)
    label.ellipsize = null
    org.fcitx.fcitx5.android.data.InputFeedbacks.bindPressHaptic(label)
    label.setOnClickListener { surface.performClick() }
    label.setOnLongClickListener { surface.performLongClick() }
    label.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    val scroll = object : HorizontalScrollView(surface.context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            label.width > width && super.dispatchTouchEvent(event)
    }.apply {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        addView(label, FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
    }
    surface.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
}

internal fun CandidateItemUi.resetWordScroll() {
    (text.parent as? HorizontalScrollView)?.scrollTo(0, 0)
}
