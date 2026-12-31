// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.input.keyboard.AlphabetKey
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import splitties.resources.styledColor

/** Read only. Both the legend and its secondary symbol belong to the real key. */
internal fun previewLetters(german: Boolean): List<List<AlphabetKey>> {
    val keys = if (german) TextKeyboard.directRows(KeyboardMode.German) else TextKeyboard.Layout
    return keys.map { it.filterIsInstance<AlphabetKey>() }.filter { it.isNotEmpty() }
}

class KeyboardLayoutPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Layout { Qwerty, Qwertz }

    private var rows = previewLetters(false)
    var layout: Layout = Layout.Qwerty
        set(value) {
            field = value
            rows = previewLetters(value == Layout.Qwertz)
            contentDescription = rows.joinToString("\n") { row -> row.joinToString(" ") { it.character } }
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

    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padX = 6f * resources.displayMetrics.density
        val padY = 4f * resources.displayMetrics.density
        val usable = width - padX * 2
        if (usable <= 0f || rows.isEmpty()) return
        val gap = minOf(3f * resources.displayMetrics.density, usable / 48f)
        val rowHeight = (height - padY * 2 - gap * rows.size) / (rows.size + 1)
        if (rowHeight <= 0f) return
        val radius = rowHeight * 0.22f
        rows.forEachIndexed { rowIndex, keys ->
            val top = padY + rowIndex * (rowHeight + gap)
            val inset = if (rowIndex == rows.lastIndex) usable * .15f else 0f
            val keyW = (usable - 2 * inset - gap * (keys.size - 1)) / keys.size
            letterPaint.textSize = minOf(rowHeight * .42f, keyW * .9f)
            keys.forEachIndexed { i, key ->
                drawKey(canvas, padX + inset + i * (keyW + gap), top, keyW, rowHeight, radius, key.character)
            }
        }
        val top = padY + rows.size * (rowHeight + gap)
        val small = usable * .18f
        letterPaint.textSize = minOf(rowHeight * .42f, small * .45f)
        drawKey(canvas, padX, top, small, rowHeight, radius, "123")
        drawKey(canvas, padX + small + gap, top, usable - small * 2 - gap * 2, rowHeight, radius, "")
        drawKey(canvas, padX + usable - small, top, small, rowHeight, radius, "⏎")
    }

    private fun drawKey(
        canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, label: String,
    ) {
        rect.set(x, y, x + w, y + h)
        canvas.drawRoundRect(rect, r, r, keyPaint)
        if (label.isEmpty()) return
        val baseline = y + h / 2 + (letterPaint.descent() + letterPaint.ascent()) / -2
        canvas.drawText(label, x + w / 2, baseline, letterPaint)
    }
}
