/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.magnifier

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * G38: a small overlay bubble that magnifies the composing strip around the caret.
 *
 * Deliberately not `PopupWindow` / `Magnifier`: a popup would take touch and window focus away from
 * the IME on every drag, and the platform `Magnifier` API needs a host view whose content we do not
 * own. This is one plain child of `InputView` painting with Canvas, fixed size, non-clickable, so it
 * cannot steal a single event — the caret drag keeps flowing through the keyboard.
 *
 * Colours come from the theme via [updateColors]; geometry comes from [CursorMagnifierPolicy]
 * (pixels in, pixels out), so there is no second copy of the placement math here.
 */
class CursorMagnifierView(
    context: Context,
    private val diameterPx: Int,
) : View(context) {

    private val density = resources.displayMetrics.density

    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private val caretPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // The bubble is ~1.7× the composing strip, so text stays readable without a platform font
        // boost; larger would overflow the fixed diameter for 10 characters.
        textSize = diameterPx * TEXT_SIZE_RATIO
        isSubpixelText = true
    }

    private val clipPath = Path()
    private val clipRect = android.graphics.RectF()

    private var showing = false
    private var windowText = ""
    private var caretInWindow = 0

    val diameter: Int get() = diameterPx

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }

    fun updateColors(surface: Int, text: Int, caret: Int) {
        surfacePaint.color = surface
        borderPaint.color = caret
        caretPaint.color = caret
        textPaint.color = text
        invalidate()
    }

    /** Paint [result] and move the bubble, or hide it when the policy says nothing to show. */
    fun render(result: CursorMagnifierPolicy.Result) {
        if (!result.visible) {
            hide()
            return
        }
        windowText = result.windowText
        caretInWindow = result.caretInWindow
        val geometry = result.geometry
        translationX = geometry.anchorCenterX - diameterPx / 2f
        translationY = geometry.anchorCenterY - diameterPx / 2f
        showing = true
        if (visibility != VISIBLE) visibility = VISIBLE
        invalidate()
    }

    fun hide() {
        if (!showing && visibility != VISIBLE) return
        showing = false
        windowText = ""
        caretInWindow = 0
        visibility = INVISIBLE
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(diameterPx, diameterPx)
    }

    override fun hasOverlappingRendering(): Boolean = false

    override fun onDraw(canvas: Canvas) {
        if (!showing) return
        val d = diameterPx.toFloat()
        val radius = d / 2f
        val inset = borderPaint.strokeWidth / 2f

        clipRect.set(inset, inset, d - inset, d - inset)
        clipPath.reset()
        clipPath.addRoundRect(clipRect, radius, radius, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRoundRect(clipRect, radius, radius, surfacePaint)

        val padTop = d * VERTICAL_PADDING_RATIO
        canvas.drawLine(radius, padTop, radius, d - padTop, caretPaint)

        if (windowText.isNotEmpty()) {
            val textWidth = textPaint.measureText(windowText)
            val fraction = if (windowText.isEmpty()) 0f
            else caretInWindow.toFloat() / windowText.length.toFloat()
            val left = radius - textWidth * fraction
            val baseline = d / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
            canvas.drawText(windowText, left, baseline, textPaint)
        }
        canvas.restore()

        canvas.drawRoundRect(clipRect, radius, radius, borderPaint)
    }

    private companion object {
        const val TEXT_SIZE_RATIO = 0.20f
        const val VERTICAL_PADDING_RATIO = 0.18f
    }
}
