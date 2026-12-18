/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.popup

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.view.View
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import kotlin.math.roundToInt

abstract class PopupContainerUi(
    override val ctx: Context,
    val theme: Theme,
    val outerBounds: Rect,
    val triggerBounds: Rect,
    val onDismissSelf: PopupContainerUi.() -> Unit
) : Ui {


    /**
     * Popup container view
     */
    abstract override val root: View

    /**
     * Offset on X axis to put this [PopupKeyboardUi] relative to popup trigger view [triggerBounds]
     */
    abstract val offsetX: Int

    /**
     * Offset on Y axis to put this [PopupKeyboardUi] relative to popup trigger view [triggerBounds]
     */
    abstract val offsetY: Int

    fun calcInitialFocusedColumn(
        columnCount: Int,
        columnWidth: Int,
        outerBounds: Rect,
        triggerBounds: Rect
    ): Int {
        // assume trigger bounds inside outer bounds
        val leftSpace = triggerBounds.left - outerBounds.left
        val rightSpace = outerBounds.right - triggerBounds.right
        var col = (columnCount - 1) / 2
        while (columnWidth * col > leftSpace) col--
        while (columnWidth * (columnCount - col - 1) > rightSpace) col++
        return col.coerceIn(0, columnCount - 1)
    }

    /**
     * column order priority: center, right, left. eg.
     * ```
     * | 6 | 4 | 2 | 0 | 1 | 3 | 5 |
     * ```
     * in case free space is not enough in right (left), just skip that cell. eg.
     * ```
     *    | 3 | 2 | 1 | 0 |(no free space)
     * (no free space)| 0 | 1 | 2 | 3 |
     * ```
     */
    fun createColumnOrder(columnCount: Int, initialFocus: Int) = IntArray(columnCount).also {
        var order = 0
        it[initialFocus] = order++
        for (i in 1 until columnCount * 2) {
            val sign = if (i % 2 == 0) -1 else 1
            val delta = (i / 2f).roundToInt()
            val nextColumn = initialFocus + sign * delta
            if (nextColumn < 0 || nextColumn >= columnCount) continue
            it[nextColumn] = order++
        }
    }

    private var fittedOffset: Point? = null

    /** Places the measured popup inside its root and preserves that position for gesture mapping. */
    fun fitToRoot(): Point {
        val width = root.measuredWidth
        val height = root.measuredHeight
        val desiredLeft = triggerBounds.left + offsetX - outerBounds.left
        val desiredTop = triggerBounds.top + offsetY - outerBounds.top
        val left = if (width > 0) {
            val maxLeft = (outerBounds.width() - width).coerceAtLeast(0)
            // v5.1 A2: an edge key's popup drifts inward by [EDGE_INSET_DP] instead of hugging the
            // screen edge, where a rounded display would clip half of it.
            val inset = minOf(root.context.dp(EDGE_INSET_DP), maxLeft)
            // Keep the same drift on the right side too: the last column must not hug the edge.
            val upper = (maxLeft - inset).coerceAtLeast(inset)
            desiredLeft.coerceIn(inset, upper)
        } else {
            desiredLeft
        }
        val top = if (height > 0) desiredTop.coerceIn(0, (outerBounds.height() - height).coerceAtLeast(0)) else desiredTop
        fittedOffset = Point(left + outerBounds.left - triggerBounds.left, top + outerBounds.top - triggerBounds.top)
        return Point(left, top)
    }

    fun changeFocus(x: Float, y: Float): Boolean {
        val fitted = fittedOffset
        return onChangeFocus(x - (fitted?.x ?: offsetX), y - (fitted?.y ?: offsetY))
    }

    /**
     * Handle focus change of this [PopupKeyboardUi].
     * [x], [y] axis are relative to container itself.
     *
     * @return Whether the gesture should be consumed, ie. no more gesture events should
     * be dispatched to the trigger view.
     */
    abstract fun onChangeFocus(x: Float, y: Float): Boolean

    abstract fun onTrigger(): KeyAction?

    companion object {
        /**
         * v5.1 A2：26 键最左/最右一列的键，长按浮层不能贴死屏幕边缘，要向内偏 12dp。
         */
        const val EDGE_INSET_DP = 12

        fun limitIndex(i: Int, limit: Int) = if (i < 0) 0 else if (i >= limit) limit - 1 else i
    }
}
