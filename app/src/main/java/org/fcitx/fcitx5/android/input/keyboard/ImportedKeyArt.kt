// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.SkinBitmaps
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.importedLayout

internal object ImportedKeyArt {
    fun make(theme: Theme, key: KeyDef.Appearance, h: Int, v: Int, opacity: Int): Drawable? {
        val layout = theme.importedLayout() ?: return null
        val role = when (key.viewId) {
            R.id.button_space, R.id.button_space_right -> "space"
            R.id.button_return -> "enter"
            R.id.button_caps -> "shift"
            R.id.button_backspace -> "backspace"
            R.id.button_lang -> "globe"
            else -> when (val value = (key as? KeyDef.Appearance.Text)?.displayText?.lowercase()) {
                ",", "，" -> "comma"
                ".", "。" -> "period"
                "?123", "？123" -> "symbols"
                "!?#" -> "punctuation"
                else -> value.orEmpty()
            }
        }
        val fallback = if (key.variant == KeyDef.Appearance.Variant.Normal) "letter" else "function"
        val name = when {
            role in layout.faces -> role
            fallback in layout.faces -> fallback
            else -> "letter"
        }
        fun face(id: String) = layout.faces[id]?.let { SkinBitmaps.decode(layout.tiles[it]) }
            ?.let { InsetDrawable(Cap(it, opacity), h, v, h, v) }
        val normal = face(name) ?: return null
        val pressed = face("$name+") ?: return normal
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    /** Keep the physical edges of wide mechanical caps instead of stretching their corners. */
    private class Cap(private val tile: Bitmap, opacity: Int) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val opacityAlpha = opacity.coerceIn(0, 100) * 255 / 100
        private val src = Rect()
        private val dst = Rect()
        init { paint.alpha = opacityAlpha }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val edge = tile.width / 3
            val side = (edge.toLong() * b.height() / tile.height).toInt()
            if (edge == 0 || b.width() <= 2 * side || b.width() <= b.height() * 1.4f) {
                canvas.drawBitmap(tile, null, b, paint)
                return
            }
            fun strip(lo: Int, hi: Int, left: Int, right: Int) {
                src.set(lo, 0, hi, tile.height)
                dst.set(left, b.top, right, b.bottom)
                canvas.drawBitmap(tile, src, dst, paint)
            }
            strip(0, edge, b.left, b.left + side)
            strip(edge, tile.width - edge, b.left + side, b.right - side)
            strip(tile.width - edge, tile.width, b.right - side, b.right)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha * opacityAlpha / 255; invalidateSelf() }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
