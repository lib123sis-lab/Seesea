// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import java.util.WeakHashMap

/** Use actual laid-out row heights, including category gaps and multiline summaries. */
internal fun balanceTabletRows(
    list: RecyclerView, fitCards: Boolean = false, rowView: (View) -> View = { it }
) {
    val density = list.resources.displayMetrics.density
    val top = list.paddingTop
    val original = WeakHashMap<View, Int>()
    val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        val manager = list.layoutManager
        val count = list.adapter?.itemCount ?: 0
        val tablet = minOf(list.rootView.width, list.rootView.height) >= 600 * density
        if (manager != null && !list.isComputingLayout && !list.isAnimating) {
            val room = list.height - list.paddingBottom - top
            val portrait = list.rootView.height > list.rootView.width
            val short = tablet && portrait && count in 1..12 && list.childCount == count
            val fit = fitCards && (!tablet || !portrait)
            val natural = if (fit && count == list.childCount) IntArray(count) else null
            var fixed = 0
            var actions = 0
            if (short || natural != null) for (i in 0 until count) {
                val outer = list.getChildAt(i)
                val child = rowView(outer)
                val flexible = child.layoutParams.height < 0 && child.isClickable && child.visibility == View.VISIBLE
                fixed += manager.getDecoratedMeasuredHeight(outer) - if (flexible) child.height else 0
                if (natural != null) {
                    val margins = outer.layoutParams as RecyclerView.LayoutParams
                    fixed += margins.topMargin + margins.bottomMargin
                    if (flexible) natural[actions] = cardContentHeight(child)
                }
                if (flexible) actions++
            }
            val minRow = when {
                fit -> fittedCardHeight(room - fixed, density, natural, actions)
                short && actions in 1..9 -> ((room - fixed - 48 * density) / actions).toInt()
                    .coerceIn(0, (148 * density).toInt())
                tablet && count in 1..20 -> (room / (count + 1))
                    .coerceAtMost(((if (portrait) 118 else 96) * density).toInt())
                else -> 0
            }
            for (i in 0 until list.childCount) {
                val child = rowView(list.getChildAt(i))
                if (child.layoutParams.height >= 0 || !child.isClickable || child.visibility != View.VISIBLE) continue
                val base = original.getOrPut(child) { child.minimumHeight }
                val homeRow = child.getTag(org.fcitx.fcitx5.android.R.id.home_menu_labels) == true
                val target = if (fit) minRow else if (homeRow && tablet && !portrait) {
                    val visibleRows = (count - 4).coerceAtLeast(1)
                    ((room - 90 * density) / visibleRows).toInt().coerceIn((48*density).toInt(), (76*density).toInt())
                } else maxOf(base, if (homeRow && tablet && portrait) {
                    val banner = minOf(240, list.resources.configuration.screenHeightDp / 5)
                    val fixed = banner + 92 + if (count >= 17) 70 else 0
                    ((room - fixed * density) / 11).toInt().coerceAtMost((92 * density).toInt())
                } else minRow)
                if (child.minimumHeight != target) child.minimumHeight = target
            }
            val first = manager.findViewByPosition(0)
            val last = if (count > 0) manager.findViewByPosition(count - 1) else null
            val extra = if (tablet && first != null && last != null && list.childCount == count &&
                list.scrollState == RecyclerView.SCROLL_STATE_IDLE)
                (room - manager.getDecoratedBottom(last) + manager.getDecoratedTop(first)).coerceAtLeast(0)
            else 0
            val start = top + extra * 2 / 5
            if (start != list.paddingTop) list.setPadding(list.paddingLeft, start, list.paddingRight, list.paddingBottom)
        }
    }
    list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnGlobalLayoutListener(listener)
        override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnGlobalLayoutListener(listener)
    })
    if (list.isAttachedToWindow) list.viewTreeObserver.addOnGlobalLayoutListener(listener)
}

// Horizontal card: measure the actual text and controls, excluding any space
// added by the previous minimumHeight. Otherwise taller rows can never shrink.
private fun cardContentHeight(card: View): Int {
    if (card !is ViewGroup) return card.measuredHeight
    var tallest = 0
    for (i in 0 until card.childCount) {
        val part = card.getChildAt(i)
        if (part.visibility != View.GONE) tallest = maxOf(tallest, part.measuredHeight)
    }
    return tallest + card.paddingTop + card.paddingBottom
}

/** Keep the usual 64dp unless a smaller height actually lets the whole page fit. */
internal fun fittedCardHeight(room: Int, density: Float, natural: IntArray?, count: Int): Int {
    val normal = (64 * density).toInt()
    if (natural == null || count == 0) return normal
    val minimum = (48 * density + 0.5f).toInt()
    var remaining = room
    natural.sort(0, count)
    for (i in count - 1 downTo 0) {
        val share = remaining / (i + 1)
        if (share < minimum) return normal
        if (natural[i] <= share) return minOf(normal, share)
        remaining -= natural[i]
    }
    return normal
}
