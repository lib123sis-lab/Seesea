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

    /** Draw into the sampled, mutable bitmap. Long translations wrap before
     * reducing the font, and the entire result stays inside the source region. */
    fun render(image: Bitmap, regions: List<PhotoText.Read>, translations: List<String>, output: File) {
        require(regions.isNotEmpty() && regions.size == translations.size)
        val canvas = Canvas(image)
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(250,251,253) }
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20,29,44) }
        regions.forEachIndexed { index, read ->
            val line = read.line
            val w = minOf(line.width, image.width.toFloat())
            val h = minOf(line.height, image.height.toFloat())
            val cx = line.cx.coerceIn(w/2, image.width - w/2)
            val cy = line.cy.coerceIn(h/2, image.height - h/2)
            val maxWidth = (w * .94f).roundToInt().coerceAtLeast(1)
            val text = translations[index].trim()
            require(text.isNotBlank())
            fun layout(size: Int): StaticLayout {
                ink.textSize = size.toFloat()
                return StaticLayout.Builder.obtain(text, 0, text.length, ink, maxWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
            }
            var low = 1
            var high = (h * .78f).toInt().coerceAtLeast(1)
            while (low < high) {
                val mid = (low + high + 1) / 2
                if (layout(mid).height <= h * .95f) low = mid else high = mid - 1
            }
            val label = layout(low)
            val checkpoint = canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(line.degrees)
            val corner = h * .09f
            canvas.drawRoundRect(-w/2, -h/2, w/2, h/2, corner, corner, background)
            canvas.scale(1f, minOf(1f, h / label.height.coerceAtLeast(1)))
            canvas.translate(-maxWidth / 2f, -label.height / 2f)
            label.draw(canvas)
            canvas.restoreToCount(checkpoint)
        }
        output.outputStream().buffered().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}

