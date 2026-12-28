// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeTint
import splitties.dimensions.dp
import kotlin.math.roundToInt

/** Keep the theme's hue. The centre always represents the unedited source colour. */
internal class ThemeColorBoard(context: Context, private val changed: (ThemeTint) -> Unit) : View(context) {
    private val field = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val inset = dp(12).toFloat()
    private var tint = ThemeTint(Color.TRANSPARENT)

    init {
        isFocusable = true
        contentDescription = context.getString(R.string.theme_main_colors)
        fun action(label: Int, dx: Int, dy: Int) {
            ViewCompat.addAccessibilityAction(this, context.getString(label)) { _, _ ->
                move(tint.rich + dx, tint.shade + dy)
                true
            }
        }
        action(R.string.theme_lighter, 0, 10)
        action(R.string.theme_darker, 0, -10)
        action(R.string.theme_richer, 10, 0)
        action(R.string.theme_paler, -10, 0)
    }

    fun show(value: ThemeTint) {
        if (value.color != tint.color || field.shader == null) {
            // Interpolate a small sample grid. Moving the thumb never rebuilds the gradient.
            val w = 41
            val h = 21
            val colors = IntArray(w * h) { i ->
                val sample = ThemeTint(value.color, 100 - i / w * 10, i % w * 5 - 100)
                sample.adjustedColor()
            }
            val bitmap = Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
            field.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            scaleField()
        }
        tint = value
        ViewCompat.setStateDescription(this, context.getString(R.string.theme_tint_value, value.shade, value.rich))
        invalidate()
    }

    private fun scaleField() {
        if (width <= 2 * inset || height <= 2 * inset) return
        val dx = (width - 2 * inset) / 40f
        val dy = (height - 2 * inset) / 20f
        field.shader?.setLocalMatrix(Matrix().apply {
            setScale(dx, dy)
            postTranslate(inset - dx / 2, inset - dy / 2)
        })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = scaleField()

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), inset, inset, field)
        val x = inset + (width - 2 * inset) * (tint.rich + 100) / 200
        val y = inset + (height - 2 * inset) * (100 - tint.shade) / 200
        ring.strokeWidth = dp(4).toFloat()
        ring.color = 0x90000000.toInt()
        canvas.drawCircle(x, y, dp(8).toFloat(), ring)
        ring.strokeWidth = dp(2).toFloat()
        ring.color = Color.WHITE
        canvas.drawCircle(x, y, dp(8).toFloat(), ring)
    }

    private fun move(rich: Int, shade: Int) {
        val next = tint.copy(rich = rich.coerceIn(-100, 100), shade = shade.coerceIn(-100, 100))
        if (next == tint) return
        show(next)
        changed(next)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> move(tint.rich - 5, tint.shade)
            KeyEvent.KEYCODE_DPAD_RIGHT -> move(tint.rich + 5, tint.shade)
            KeyEvent.KEYCODE_DPAD_UP -> move(tint.rich, tint.shade + 5)
            KeyEvent.KEYCODE_DPAD_DOWN -> move(tint.rich, tint.shade - 5)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 2 * inset || height <= 2 * inset) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> Unit
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent.requestDisallowInterceptTouchEvent(false)
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) return true
                performClick()
            }
            else -> return true
        }
        move(((event.x - inset) * 200 / (width - 2 * inset) - 100).roundToInt(),
            (100 - (event.y - inset) * 200 / (height - 2 * inset)).roundToInt())
        return true
    }
}
