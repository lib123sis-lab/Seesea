// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import splitties.dimensions.dp
import kotlin.math.roundToInt

internal fun showFontColorPicker(ctx: Context, initial: Int, save: (Int) -> Unit) {
    val hsv = FloatArray(3)
    Color.colorToHSV(initial, hsv)
    val column = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(8), dp(24), 0)
    }
    val sample = TextView(ctx).apply {
        text = "Seesea  0123456789\n" + ctx.getString(R.string.library_preview)
        typeface = AppearanceFonts.baseTypeface(ctx, ThemeManager.prefs.keyboardFontFamily.getValue())
        setPadding(dp(6), dp(6), dp(6), dp(6))
        textSize = 19f
        gravity = Gravity.CENTER
    }
    val values = TextView(ctx).apply {
        textSize = 13f
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, dp(10))
    }
    val square = ColorField(ctx, hsv, false)
    val hue = ColorField(ctx, hsv, true)
    val backdrop = GradientDrawable().apply { cornerRadius = ctx.dp(12).toFloat() }
    sample.background = backdrop
    fun update() {
        val rgb = Color.HSVToColor(hsv)
        sample.setTextColor(rgb)
        backdrop.setColor(if (androidx.core.graphics.ColorUtils.calculateLuminance(rgb) > .18)
            0xff202124.toInt() else Color.WHITE)
        values.text = ctx.getString(R.string.font_hsv_values, hsv[0].roundToInt(),
            (hsv[1] * 100).roundToInt(), (hsv[2] * 100).roundToInt())
        square.invalidate()
        hue.invalidate()
    }
    square.changed = { update() }
    hue.changed = { update() }
    column.addView(square, -1, ctx.dp(152))
    column.addView(hue, -1, ctx.dp(44))
    column.addView(values, -1, -2)
    val colors = LinearLayout(ctx)
    for ((index, hex) in listOf("#17191C", "#FFFFFF", "#C83256", "#F29120", "#158267", "#216ADD", "#8952CC").withIndex()) {
        val rgb = Color.parseColor(hex)
        colors.addView(View(ctx).apply {
            contentDescription = ctx.resources.getStringArray(R.array.font_color_names)[index]
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(rgb)
                setStroke(ctx.dp(1), 0x55808080)
            }
            setOnClickListener { Color.colorToHSV(rgb, hsv); update() }
        }, LinearLayout.LayoutParams(0, ctx.dp(32), 1f).apply { setMargins(ctx.dp(2), 0, ctx.dp(2), 0) })
    }
    column.addView(colors, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dp(12) })
    column.addView(sample, -1, -2)
    sample.minimumHeight = ctx.dp(52)
    update()
    materialDialogBuilder(ctx)
        .setTitle(R.string.font_color)
        .setView(ScrollView(ctx).apply { addView(column) })
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(R.string.font_reset) { _, _ -> save(0) }
        .setPositiveButton(android.R.string.ok) { _, _ -> save(Color.HSVToColor(hsv)) }
        .show()
}

private class ColorField(ctx: Context, val hsv: FloatArray, val hue: Boolean) : View(ctx) {
    var changed: () -> Unit = {}
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ramp = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
    private val radius = dp(7).toFloat()
    private val outline = dp(4).toFloat()
    // The shaders, thumb and inverse touch mapping share the same usable bounds.
    private val inset = radius + outline / 2 + 1f
    private val spanX get() = (width - 2 * inset).coerceAtLeast(1f)
    private val spanY get() = (height - 2 * inset).coerceAtLeast(1f)
    private val shade = floatArrayOf(0f, 1f, 1f)

    init {
        contentDescription = ctx.getString(if (hue) R.string.font_hue else R.string.font_sv)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        shade[0] = hsv[0]
        paint.style = Paint.Style.FILL
        val top = if (hue) (h - dp(16)) / 2 else 0f
        paint.shader = LinearGradient(inset, 0f, inset + spanX, 0f,
            if (hue) ramp else intArrayOf(Color.WHITE, Color.HSVToColor(shade)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, top, w, h - top, radius, radius, paint)
        if (!hue) {
            paint.shader = LinearGradient(0f, inset, 0f, inset + spanY, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        }
        paint.shader = null
        paint.style = Paint.Style.STROKE
        val x = inset + (if (hue) hsv[0] / 360f else hsv[1]) * spanX
        val y = if (hue) h / 2 else inset + (1f - hsv[2]) * spanY
        paint.color = Color.BLACK
        paint.strokeWidth = outline
        canvas.drawCircle(x, y, radius, paint)
        paint.color = Color.WHITE
        paint.strokeWidth = dp(2).toFloat()
        canvas.drawCircle(x, y, radius, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> Unit
            MotionEvent.ACTION_UP -> performClick()
            else -> return true
        }
        val x = ((event.x - inset) / spanX).coerceIn(0f, 1f)
        if (hue) hsv[0] = x * 360f else {
            hsv[1] = x
            hsv[2] = 1f - ((event.y - inset) / spanY).coerceIn(0f, 1f)
        }
        changed()
        return true
    }
}
