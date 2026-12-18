// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.exifinterface.media.ExifInterface
import org.fcitx.fcitx5.android.data.theme.CandidateBackgroundSizing
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import kotlin.math.max
import kotlin.math.roundToInt

/** The same source rectangle drives the rounded guide and the exported rectangular bitmap. */
internal class CandidatePhotoFrame(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val frame = RectF()
    private val imageBounds = RectF()
    private val mask = Path()
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = density
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val transform = Matrix()
    private var photo: Bitmap? = null
    private var cx = .5f
    private var cy = .5f
    private var zoom = 1f
    private var turns = 0
    private var scale = 1f
    private val sourceWidth get() = (if (turns % 2 == 0) photo?.width else photo?.height) ?: 0
    private val sourceHeight get() = (if (turns % 2 == 0) photo?.height else photo?.width) ?: 0

    fun position() = floatArrayOf(cx, cy, zoom, turns.toFloat())

    fun bind(bitmap: Bitmap, position: FloatArray? = null) {
        photo = bitmap
        restorePosition(position)
    }

    // Restore before async decode so a second rotation cannot save default coordinates.
    fun restorePosition(position: FloatArray?) {
        if (position != null && position.size == 4 && position.all { it.isFinite() }) {
            cx = position[0]
            cy = position[1]
            zoom = position[2].coerceIn(1f, 12f)
            turns = position[3].toInt() and 3
        }
        update()
    }

    fun rotate() {
        turns = (turns + 1) and 3
        val oldX = cx
        cx = 1f - cy
        cy = oldX
        update()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val ratio = resources.configuration.screenWidthDp.coerceAtLeast(240).toFloat() / KawaiiBarComponent.HEIGHT
        val span = minOf((w - 32f * density).coerceAtLeast(0f), h * ratio * .85f)
        frame.set(-span / 2, -span / ratio / 2, span / 2, span / ratio / 2)
        frame.offset(w / 2f, h / 2f)
        val radius = frame.height() / 3f
        mask.reset()
        mask.fillType = Path.FillType.EVEN_ODD
        mask.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        mask.addRoundRect(frame, radius, radius, Path.Direction.CW)
        update()
    }

    private fun update() {
        val image = photo ?: return
        if (frame.isEmpty) return
        scale = max(frame.width() / sourceWidth, frame.height() / sourceHeight) * zoom
        val dx = minOf(.5f, frame.width() / (2 * sourceWidth * scale))
        val dy = minOf(.5f, frame.height() / (2 * sourceHeight * scale))
        cx = cx.coerceIn(dx, 1f - dx)
        cy = cy.coerceIn(dy, 1f - dy)
        transform.setTranslate(-image.width / 2f, -image.height / 2f)
        transform.postRotate(turns * 90f)
        transform.postScale(scale, scale)
        transform.postTranslate(frame.centerX() + (.5f - cx) * sourceWidth * scale,
            frame.centerY() + (.5f - cy) * sourceHeight * scale)
        imageBounds.set(0f, 0f, image.width.toFloat(), image.height.toFloat())
        transform.mapRect(imageBounds)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val image = photo ?: return
        canvas.drawBitmap(image, transform, paint)
        val saved = canvas.save()
        canvas.clipRect(imageBounds)
        canvas.drawPath(mask, SHADE)
        canvas.restoreToCount(saved)
        canvas.drawRoundRect(frame, frame.height() / 3f, frame.height() / 3f, edge)
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var focusX = 0f
        private var focusY = 0f

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            focusX = detector.focusX
            focusY = detector.focusY
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            // Keep the source point under the fingers as the midpoint moves,
            // including a two-finger pan at the maximum zoom.
            val old = zoom
            zoom = (zoom * detector.scaleFactor).coerceIn(1f, 12f)
            val ratio = old / zoom
            cx += (focusX - frame.centerX() - (detector.focusX - frame.centerX()) * ratio) / (scale * sourceWidth)
            cy += (focusY - frame.centerY() - (detector.focusY - frame.centerY()) * ratio) / (scale * sourceHeight)
            focusX = detector.focusX
            focusY = detector.focusY
            update()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val drag = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            // Parallel fingers can pan without ever crossing ScaleGestureDetector's
            // span threshold. GestureDetector already tracks their shared midpoint.
            // Once a pinch starts, only onScale may move the image.
            if (e2.pointerCount <= 2 && !pinch.isInProgress) {
                cx += distanceX / (sourceWidth * scale)
                cy += distanceY / (sourceHeight * scale)
                update()
            }
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            cx = .5f
            cy = .5f
            zoom = 1f
            update()
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (photo == null || frame.isEmpty || !isEnabled) return false
        pinch.onTouchEvent(event)
        drag.onTouchEvent(event)
        return true
    }

    fun snapshot(): Bitmap? {
        val image = photo ?: return null
        if (frame.isEmpty) return null
        val w = width.coerceIn(1, 2048)
        val h = (w * frame.height() / frame.width()).roundToInt().coerceAtLeast(1)
        val matrix = Matrix(transform)
        matrix.postTranslate(-frame.left, -frame.top)
        matrix.postScale(w / frame.width(), h / frame.height())
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(image, matrix, paint)
        }
    }

    companion object {
        private val SHADE = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x90000000.toInt() }

        fun decode(context: Context, uri: Uri): Bitmap {
            val resolver = context.contentResolver
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            requireNotNull(resolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, options) }
            options.inSampleSize = CandidateBackgroundSizing.sampleSize(options.outWidth, options.outHeight)
            options.inJustDecodeBounds = false
            val image = requireNotNull(resolver.openInputStream(uri)).use {
                requireNotNull(BitmapFactory.decodeStream(it, null, options))
            }
            val exif = try {
                resolver.openInputStream(uri)?.use { ExifInterface(it) }
            } catch (_: java.io.IOException) { null } ?: return image
            if (!exif.isFlipped && exif.rotationDegrees == 0) return image
            val matrix = Matrix()
            if (exif.isFlipped) matrix.setScale(-1f, 1f)
            matrix.postRotate(exif.rotationDegrees.toFloat())
            return Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true).also {
                if (it !== image) image.recycle()
            }
        }
    }
}
