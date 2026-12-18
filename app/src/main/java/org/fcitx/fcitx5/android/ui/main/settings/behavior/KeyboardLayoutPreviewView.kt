// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import splitties.resources.styledColor

/**
 * 极简键盘缩略图：只画键帽和字母，用来在「键盘布局」页里区分 QWERTY / QWERTZ。
 *
 * 不追求和真实键盘一致，只求一眼能看出 z 与 y 的位置差异，所以按比例画 4 行固定键位。
 */
class KeyboardLayoutPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Layout { Qwerty, Qwertz }

    var layout: Layout = Layout.Qwerty
        set(value) {
            field = value
            invalidate()
        }

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.styledColor(android.R.attr.colorBackground)
        setShadowLayer(1.5f, 0f, 1f, 0x22000000)
    }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.styledColor(android.R.attr.textColorPrimary)
        textAlign = Paint.Align.CENTER
    }

    private val rows = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("z", "x", "c", "v", "b", "n", "m"),
        listOf("123", "", ""),
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padX = 6f * resources.displayMetrics.density
        val padY = 4f * resources.displayMetrics.density
        val gap = 3f * resources.displayMetrics.density
        val rowHeight = (height - padY * 2 - gap * 3) / 4f
        letterPaint.textSize = rowHeight * 0.42f
        val radius = rowHeight * 0.22f

        // 第三行的 z/y 位置随 layout 变，其余不变。
        val third = rows[2].toMutableList().apply {
            if (layout == Layout.Qwertz) {
                val z = indexOf("z")
                val y = indexOf("y")
                if (z >= 0 && y >= 0) {
                    this[z] = "y"
                    this[y] = "z"
                }
            }
        }
        val drawRows = listOf(rows[0], rows[1], third, rows[3])

        drawRows.forEachIndexed { rowIndex, keys ->
            val top = padY + rowIndex * (rowHeight + gap)
            val usable = width - padX * 2
            if (rowIndex == 3) {
                // 底行：123 + 空格 + 回车
                val small = usable * 0.18f
                val spaceW = usable - small * 2 - gap * 2
                drawKey(canvas, padX, top, small, rowHeight, radius, "123")
                drawKey(canvas, padX + small + gap, top, spaceW, rowHeight, radius, "")
                drawKey(canvas, padX + small + gap + spaceW + gap, top, small, rowHeight, radius, "⏎")
                return@forEachIndexed
            }
            val keyW = (usable - gap * (keys.size - 1)) / keys.size
            keys.forEachIndexed { i, label ->
                drawKey(canvas, padX + i * (keyW + gap), top, keyW, rowHeight, radius, label)
            }
        }
    }

    private fun drawKey(
        canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, label: String,
    ) {
        val rect = RectF(x, y, x + w, y + h)
        canvas.drawRoundRect(rect, r, r, keyPaint)
        if (label.isEmpty()) return
        val baseline = y + h / 2 + (letterPaint.descent() + letterPaint.ascent()) / -2
        canvas.drawText(label, x + w / 2, baseline, letterPaint)
    }
}
