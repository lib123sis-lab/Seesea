// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.graphics.Canvas
import android.widget.TextView

// The app must retain focus for live output. Android hides its native cursor on an unfocused view.
internal fun TextView.drawDraftCaret(canvas: Canvas, offset: Int) {
    val lines = layout ?: return
    if (offset !in 0..lines.text.length) return
    val line = lines.getLineForOffset(offset)
    val x = totalPaddingLeft + lines.getPrimaryHorizontal(offset)
    val top = totalPaddingTop + lines.getLineTop(line)
    val bottom = totalPaddingTop + lines.getLineBottom(line)
    val radius = resources.displayMetrics.density
    val previous = paint.color
    paint.color = currentTextColor
    canvas.drawRoundRect(x - radius, top.toFloat(), x + radius, bottom.toFloat(), radius, radius, paint)
    paint.color = previous
}
