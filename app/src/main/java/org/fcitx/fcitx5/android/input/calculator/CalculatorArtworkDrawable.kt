// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.calculator

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Calculator-local color relationships and negative space; no framed painting or bitmap. */
internal class CalculatorArtworkDrawable private constructor(private val colors: Palette) : Drawable() {
    internal data class Palette(val family: Int, val field: Int, val fieldInk: Int,
        val action: Int, val actionInk: Int, val control: Int, val controlInk: Int)

    companion object {
        private fun rgb(hex: Int) = hex or (0xff shl 24)
        fun palette(name: String): Palette? {
            val dark = name.endsWith("深色")
            return when {
                name.startsWith("南看海") -> Palette(3, rgb(if(dark)0x264451 else 0xd6e9ed), rgb(if(dark)0xe6f4ef else 0x173c50),
                    rgb(if(dark)0x91bcc9 else 0xc3dfe6), rgb(0x173c50),
                    rgb(if(dark)0xbd8b82 else 0xe5b6a6), rgb(0x243d4a))
                else -> null
            }
        }
        fun forTheme(name: String): CalculatorArtworkDrawable? = palette(name)?.let(::CalculatorArtworkDrawable)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.scale(b.width()/120f, b.height()/80f)
        canvas.drawColor(colors.field)
        when(colors.family) {
            3 -> {
                // A low warm shore and thin horizon counter the long horizontal number line.
                paint.color = colors.control
                canvas.drawPath(Path().apply {
                    moveTo(0f, 71f); cubicTo(24f, 69f, 33f, 76f, 51f, 80f)
                    lineTo(0f, 80f); close()
                }, paint)
                paint.color = colors.action
                canvas.drawPath(Path().apply {
                    moveTo(38f, 4f); cubicTo(56f, 8f, 76f, 2f, 120f, 7f)
                    lineTo(120f, 10f); cubicTo(80f, 5f, 54f, 12f, 38f, 7f); close()
                }, paint)
            }
        }
        canvas.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Suppress("DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
