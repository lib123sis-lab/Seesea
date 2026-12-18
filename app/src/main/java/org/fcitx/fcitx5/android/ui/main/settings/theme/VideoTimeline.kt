// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.os.Build
import android.view.View
import kotlinx.coroutines.*

/** Fixed-size filmstrip. Never extract frames in the touch or draw path. */
internal class VideoTimeline(context: Context) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val mask = Path()
    private val thumbs = arrayOfNulls<Bitmap>(8)
    private var source = ""
    private var duration = 0L
    private var job: Job? = null
    private var leftEdge = 0f
    private var rightEdge = 1f

    fun range(start: Float, end: Float) {
        leftEdge = start
        rightEdge = end
        invalidate()
    }

    fun bind(path: String, length: Long) {
        if (path == source && duration == length) return
        job?.cancel()
        thumbs.fill(null)
        source = path
        duration = length
        invalidate()
        if (isAttachedToWindow) load()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        load()
    }
    override fun onDetachedFromWindow() {
        job?.cancel()
        thumbs.fill(null)
        super.onDetachedFromWindow()
    }
    private fun load() {
        if (Build.VERSION.SDK_INT < 28 || source.isEmpty()) return
        val path = source
        val length = duration
        job = CoroutineScope(Dispatchers.IO).launch {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(path)
                for (i in thumbs.indices) {
                    ensureActive()
                    val image = reader.getScaledFrameAtTime(length * 1000L * (2 * i + 1) / (2 * thumbs.size),
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 172, 144) ?: continue
                    withContext(Dispatchers.Main) {
                        thumbs[i] = image
                        invalidate()
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Missing thumbnails must not disable the time handles.
            } finally { runCatching { reader.release() } }
        }
    }
    override fun onDraw(canvas: Canvas) {
        val w = (width - paddingLeft - paddingRight).toFloat()
        if (w <= 0f) return
        val h = height.toFloat()
        canvas.save()
        canvas.translate(paddingLeft.toFloat(), 0f)
        mask.rewind()
        bounds.set(0f, 0f, w, h)
        mask.addRoundRect(bounds, h / 4, h / 4, Path.Direction.CW)
        canvas.clipPath(mask)
        val cell = w / thumbs.size
        paint.alpha = 255
        for (i in thumbs.indices) {
            val image = thumbs[i] ?: continue
            val x = if (layoutDirection == LAYOUT_DIRECTION_RTL) w - (i+1)*cell else i*cell
            val scale = maxOf(cell / image.width, h / image.height)
            val dx = (cell - image.width * scale) / 2
            val dy = (h - image.height * scale) / 2
            bounds.set(x + dx, dy, x + cell - dx, h - dy)
            canvas.save()
            canvas.clipRect(x, 0f, x + cell, h)
            canvas.drawBitmap(image, null, bounds, paint)
            canvas.restore()
        }
        if (layoutDirection == LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, w / 2, h / 2)
        paint.color = 0xAA000000.toInt()
        canvas.drawRect(0f, 0f, leftEdge * w, h, paint)
        canvas.drawRect(rightEdge * w, 0f, w, h, paint)
        canvas.restore()
    }
}
