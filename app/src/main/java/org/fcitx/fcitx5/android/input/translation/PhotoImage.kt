// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.roundToInt

internal object PhotoImage {
    // Never decode a full-resolution phone photograph into the keyboard process.
    private const val MAX_SIDE = 1600
    fun load(file: File): Bitmap {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, opts)
        require(opts.outWidth > 0 && opts.outHeight > 0)
        val side = maxOf(opts.outWidth, opts.outHeight)
        while (side / opts.inSampleSize.coerceAtLeast(1) > MAX_SIDE * 3 / 2) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        opts.inJustDecodeBounds = false
        opts.inMutable = true
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        val exif = ExifInterface(file)
        val raw = requireNotNull(BitmapFactory.decodeFile(file.path, opts))
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(raw.width, raw.height))
        if (!exif.isFlipped && exif.rotationDegrees == 0 && scale == 1f) return raw
        return try {
            val matrix = Matrix().apply {
                setScale(if (exif.isFlipped) -scale else scale, scale)
                postRotate(exif.rotationDegrees.toFloat())
            }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        } finally {
            raw.recycle()
        }
    }

    fun save(image: Bitmap, png: File) {
        png.outputStream().buffered().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun layout(text: String, size: Float, width: Int, color: Int): StaticLayout {
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
        }
        val max = minOf(width, kotlin.math.ceil(Layout.getDesiredWidth(text, ink)).toInt().coerceAtLeast(1))
        return StaticLayout.Builder.obtain(text, 0, text.length, ink, max)
            .setIncludePad(true).build()
    }

    private fun Canvas.write(label: StaticLayout, x: Int, y: Int) {
        val save = save()
        translate(x.toFloat(), y.toFloat())
        label.draw(this)
        restoreToCount(save)
    }

    /** Annotate adjacent space first. Dense pages get a bilingual margin instead
     * of losing source pixels or shrinking the translation into its OCR box. */
    fun annotate(image: Bitmap, regions: List<PhotoText.Read>, translations: List<String?>): Bitmap {
        require(regions.isNotEmpty() && regions.size == translations.size)
        val width = image.width
        val height = image.height
        val unit = (maxOf(width, height) / 56f).coerceAtLeast(14f)
        val gap = (unit * .32f).roundToInt()
        val pad = (unit * .48f).roundToInt()
        val dark = Color.rgb(16, 40, 52)
        val placement = PhotoAnnotations(width, height, regions.map { it.line }, gap)
        val nearby = mutableListOf<Pair<PhotoAnnotations.Box, StaticLayout>>()
        data class Note(val center: Float, val source: StaticLayout, val target: StaticLayout)
        val margin = mutableListOf<Note>()
        val column = maxOf(width / 2, (unit * 18).roundToInt())
        var used = pad
        regions.forEachIndexed { i, read ->
            if (!PhotoText.needsTranslation(read.text)) return@forEachIndexed
            val text = translations[i]?.trim() ?: return@forEachIndexed
            require(text.isNotEmpty())
            val size = (read.line.height * .63f).coerceIn(unit, unit * 1.65f)
            fun tryNearby(font: Float, maxWidth: Int): Boolean {
                val label = layout(text, font, maxWidth.coerceAtLeast(1), Color.WHITE)
                if (label.lineCount > 3) return false
                val box = placement.place(i, label.width + 2 * pad, label.height + gap) ?: return false
                nearby += box to label
                return true
            }
            val available = (width * .57f).toInt()
            val compact = minOf(available, (width * .46f).toInt() - 2 * pad)
            if (!tryNearby(size, available) && !tryNearby(unit, compact)) {
                val original = layout(read.text, unit * .85f, column - 4 * pad, Color.rgb(67, 90, 103))
                val target = layout(text, unit * 1.1f, column - 4 * pad, dark)
                margin += Note(read.line.cy, original, target)
                used += original.height + target.height + 3 * pad
            }
        }
        val extra = margin.isNotEmpty()
        val outWidth = if (extra) width + column else width
        val outHeight = if (extra) maxOf(height, minOf(used, 6_000_000 / outWidth, 30000)) else height
        // A frame can still be on the render thread when the next one is composed.
        // Use a new destination and never change or recycle a published bitmap.
        val result = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        Canvas(result).let { canvas ->
            canvas.drawColor(Color.rgb(239, 245, 247))
            canvas.drawBitmap(image, 0f, 0f, null)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val radius = pad.toFloat()
            for ((box, label) in nearby) {
                val rect = RectF(box.x.toFloat(), box.y.toFloat(), box.right.toFloat(), box.bottom.toFloat())
                paint.color = Color.argb(237, 16, 40, 52)
                canvas.drawRoundRect(rect, radius, radius, paint)
                canvas.write(label, box.x + pad, box.y + gap / 2)
            }
            if (extra) {
                canvas.translate(width.toFloat(), 0f)
                val scale = minOf(1f, outHeight.toFloat() / used)
                canvas.scale(scale, scale)
                var y = pad
                paint.color = Color.WHITE
                var slack = (outHeight - used).coerceAtLeast(0)
                for ((center, source, target) in margin) {
                    val desired = (center - (source.height + target.height) / 2f - pad).roundToInt()
                    val shift = (desired - y).coerceIn(0, slack)
                    y += shift
                    slack -= shift
                    val bottom = y + source.height + target.height + 2 * pad
                    canvas.drawRoundRect(radius, y.toFloat(), column - radius, bottom.toFloat(), radius, radius, paint)
                    canvas.write(source, 2 * pad, y + pad)
                    canvas.write(target, 2 * pad, y + pad + source.height)
                    y = bottom + pad
                }
            }
        }
        return result
    }
}
