// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.*

/** Hold foreground silhouettes still when the live-photo camera drifts relative to the cover. */
internal class RiverForeground(image: Bitmap) {
    private val scale = image.width / 768f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        strokeJoin = Paint.Join.ROUND
    }
    private val fixed = Path().apply {
        // Keep both moored hulls out of Anqing's sunset shimmer.
        addRect(0f, 352f, 196f, 389f, Path.Direction.CW)
        addRect(592f, 347f, 768f, 376f, Path.Direction.CW)
        transform(Matrix().apply { setScale(scale, image.height / 576f) })
    }

    fun draw(canvas: Canvas) {
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeWidth = 10f * scale
        paint.alpha = 85
        canvas.drawPath(fixed, paint)
        paint.strokeWidth = 5f * scale
        paint.alpha = 115
        canvas.drawPath(fixed, paint)
        paint.style = Paint.Style.FILL
        paint.alpha = 255
        canvas.drawPath(fixed, paint)
    }
}
