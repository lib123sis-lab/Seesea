// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Rect
import java.util.WeakHashMap

/**
 * Painted-pixel bounds for character artwork, shared by the base atlas and the extension packs.
 *
 * The base atlas and the extension sheets both carry transparent margins, and the extension poses
 * are trimmed at decode time. Measuring both against the same "painted box" is what keeps the
 * character the same size before and after a tap reaction: blending, poses and animation frames
 * are fitted by their painted pixels instead of their raw bitmap rectangles.
 *
 * Scans are cached per bitmap; [warm] runs them on the background decode thread so the main thread
 * only ever does a map lookup while drawing.
 */
object ArtworkBounds {
    private const val ALPHA_THRESHOLD = 8

    private val cache = WeakHashMap<Bitmap, MutableMap<String, Rect>>()

    fun of(bitmap: Bitmap, frame: Rect): Rect {
        val width = frame.width()
        val height = frame.height()
        if (width <= 0 || height <= 0) {
            return Rect(frame.left, frame.top, frame.left + width.coerceAtLeast(1), frame.top + height.coerceAtLeast(1))
        }
        val key = keyOf(frame)
        synchronized(cache) { cache[bitmap]?.get(key) }?.let { return Rect(it) }
        val computed = scan(bitmap, frame)
        synchronized(cache) { cache.getOrPut(bitmap) { HashMap() }[key] = Rect(computed) }
        return computed
    }

    /** Pre-computes bounds for [frames] on the calling (background) thread. */
    fun warm(bitmap: Bitmap, frames: Collection<Rect>) {
        for (frame in frames) of(bitmap, frame)
    }

    fun clear() = synchronized(cache) { cache.clear() }

    private fun keyOf(frame: Rect) = "${frame.left},${frame.top},${frame.width()},${frame.height()}"

    private fun scan(bitmap: Bitmap, frame: Rect): Rect {
        val width = frame.width()
        val height = frame.height()
        val fallback = Rect(frame.left, frame.top, frame.left + width, frame.top + height)
        if (bitmap.isRecycled) return fallback
        return try {
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, frame.left, frame.top, width, height)
            var minX = width
            var minY = height
            var maxX = -1
            var maxY = -1
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    if ((pixels[row + x] ushr 24) > ALPHA_THRESHOLD) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX < 0) fallback
            else Rect(frame.left + minX, frame.top + minY, frame.left + maxX + 1, frame.top + maxY + 1)
        } catch (_: Exception) {
            fallback
        }
    }
}
