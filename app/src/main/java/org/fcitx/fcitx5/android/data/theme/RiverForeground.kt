// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.*

/** Hold foreground silhouettes still when the live-photo camera drifts relative to the cover. */
internal class RiverForeground(scene: String, image: Bitmap) {
    private val scale = image.width / 768f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        strokeJoin = Paint.Join.ROUND
    }
    private val fixed = Path().apply {
        // Coordinates measured at 768 px width, including the sky above the Guilin clip.
        when (scene) {
            "Guilin" -> {
                moveTo(0f, 470f)
                lineTo(205f, 447f)
                lineTo(207f, 460f)
                lineTo(286f, 447f)
                lineTo(303f, 468f)
                lineTo(0f, 539f)
                close()
                addOval(RectF(513f, 417f, 559f, 535f), Path.Direction.CW)
                addOval(RectF(519f, 417f, 563f, 436f), Path.Direction.CW)
                // Preserve the thin iron hoop, including its diagonal support, with
                // open water on both sides. Stroke geometry is built only once.
                val hoop = Path().apply {
                    moveTo(480f, 612f)
                    cubicTo(458f, 467f, 683f, 448f, 662f, 612f)
                    moveTo(503f, 528f)
                    lineTo(514f, 612f)
                    moveTo(573f, 612f)
                    lineTo(657f, 545f)
                }
                val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 17f }
                val outline = Path()
                stroke.getFillPath(hoop, outline)
                op(outline, Path.Op.UNION)
            }
            "Erhai" -> {
                addRect(0f, 395f, 768f, 432f, Path.Direction.CW)
                addOval(RectF(482f, 374f, 524f, 407f), Path.Direction.CW)
            }
            "Putuo" -> {
                // Keep both moored hulls and the anchor out of the sunset shimmer.
                addRect(0f, 352f, 196f, 389f, Path.Direction.CW)
                addRect(592f, 347f, 768f, 376f, Path.Direction.CW)
            }
        }
        transform(Matrix().apply { setScale(scale, image.height / when (scene) {
            "Guilin" -> 612f
            "Erhai" -> 432f
            else -> 576f
        }) })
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
