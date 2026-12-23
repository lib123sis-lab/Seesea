/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.Gravity
import android.widget.TextView
import androidx.core.graphics.withSave
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@SuppressLint("AppCompatCustomView")
class AutoScaleTextView @JvmOverloads constructor(
    context: Context?,
    attributeSet: AttributeSet? = null
) : TextView(context, attributeSet) {

    enum class Mode {
        /**
         * do not scale or ellipse text, overflow when cannot fit width
         */
        None,
        /**
         * only scale in X axis, makes text looks "condensed" or "slim"
         */
        Horizontal,
        /**
         * scale both in X and Y axis, align center vertically
         */
        Proportional
    }

    var scaleMode = Mode.None
        set(value) {
            if (field == value) return
            field = value
            needsMeasureText = true
            needsCalculateTransform = true
            requestLayout()
            invalidate()
        }

    // Small punctuation under an icon must align its visible mark, not the font baseline.
    internal var centerGlyphInk = false
        set(value) {
            if (field == value) return
            field = value
            needsMeasureText = true
            needsCalculateTransform = true
            requestLayout()
            invalidate()
        }

    private lateinit var text: String

    private var measuredFace: android.graphics.Typeface? = null
    private var measuredSize = -1f
    private var needsMeasureText = true
    private val fontMetrics = Paint.FontMetrics()
    private val textBounds = Rect()
    private val inkBounds = Rect()

    private var needsCalculateTransform = true
    private var translateY = 0.0f
    private var translateX = 0.0f
    private var textScaleX = 1.0f
    private var textScaleY = 1.0f

    override fun setText(charSequence: CharSequence?, bufferType: BufferType) {
        // setText can be called in super constructor
        if (!::text.isInitialized || charSequence == null || !text.contentEquals(charSequence)) {
            needsMeasureText = true
            needsCalculateTransform = true
            text = charSequence?.toString() ?: ""
            requestLayout()
            invalidate()
        }
    }

    override fun getText(): CharSequence {
        return text
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val g61 = org.fcitx.fcitx5.android.BuildConfig.DEBUG && G61MeasureProbe.inKey()
        val wall = if (g61) G61MeasureProbe.wall() else 0L
        val cpu = if (g61) G61MeasureProbe.cpu() else 0L
        try {
            val widthMode = MeasureSpec.getMode(widthMeasureSpec)
            val widthSize = MeasureSpec.getSize(widthMeasureSpec)
            val heightMode = MeasureSpec.getMode(heightMeasureSpec)
            val heightSize = MeasureSpec.getSize(heightMeasureSpec)
            val width = measureTextBounds().width() + paddingLeft + paddingRight
            val height = ceil(fontMetrics.bottom - fontMetrics.top + paddingTop + paddingBottom).toInt()
            val maxHeight = if (maxHeight >= 0) maxHeight else Int.MAX_VALUE
            val maxWidth = if (maxWidth >= 0) maxWidth else Int.MAX_VALUE
            setMeasuredDimension(
                measure(widthMode, widthSize, min(max(width, minimumWidth), maxWidth)),
                measure(heightMode, heightSize, min(max(height, minimumHeight), maxHeight))
            )
        } finally {
            if (g61) G61MeasureProbe.textEnd(wall, cpu)
        }
    }

    private fun measure(specMode: Int, specSize: Int, calculatedSize: Int): Int = when (specMode) {
        MeasureSpec.EXACTLY -> specSize
        MeasureSpec.AT_MOST -> min(calculatedSize, specSize)
        else -> calculatedSize
    }

    private fun measureTextBounds(): Rect {
        val paint = paint
        if (needsMeasureText || measuredFace !== paint.typeface || measuredSize != paint.textSize) {
            measuredFace = paint.typeface
            measuredSize = paint.textSize
            needsCalculateTransform = true
            paint.getFontMetrics(fontMetrics)
            val codePointCount = Character.codePointCount(text, 0, text.length)
            if (codePointCount == 1) {
                // use actual text bounds when there is only one "character",
                // eg. full-width punctuation
                paint.getTextBounds(text, 0, text.length, textBounds)
            } else {
                textBounds.set(
                    /* left = */ 0,
                    /* top = */ floor(fontMetrics.top).toInt(),
                    /* right = */ ceil(paint.measureText(text)).toInt(),
                    /* bottom = */ ceil(fontMetrics.bottom).toInt()
                )
            }
            // A CJK font's global top/bottom include rare outliers. Reserving that entire
            // box twice leaves the letter almost no height under a secondary number.
            if (scaleMode == Mode.Proportional && text.isNotEmpty()) {
                val ink = if (codePointCount == 1) textBounds else inkBounds.also {
                    paint.getTextBounds(text, 0, text.length, it)
                }
                val em = paint.textSize
                fontMetrics.top = min(-0.84f * em, ink.top.toFloat())
                fontMetrics.bottom = max(0.22f * em, ink.bottom.toFloat())
                if (centerGlyphInk && codePointCount == 1 && !ink.isEmpty) {
                    fontMetrics.top = ink.top.toFloat()
                    fontMetrics.bottom = ink.bottom.toFloat()
                }
            }
            needsMeasureText = false
        }
        return textBounds
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (needsCalculateTransform || changed) {
            calculateTransform(right - left, bottom - top)
            needsCalculateTransform = false
        }
    }

    private fun calculateTransform(viewWidth: Int, viewHeight: Int) {
        val contentWidth = (viewWidth - paddingLeft - paddingRight).coerceAtLeast(0)
        val contentHeight = (viewHeight - paddingTop - paddingBottom).coerceAtLeast(0)
        measureTextBounds()
        val textWidth = textBounds.width()
        @SuppressLint("RtlHardcoded")
        val shouldAlignLeft = gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.LEFT
        val naturalHeight = fontMetrics.bottom - fontMetrics.top
        when (scaleMode) {
            Mode.None -> { textScaleX = 1f; textScaleY = 1f }
            Mode.Horizontal -> {
                textScaleX = if (textWidth > contentWidth && textWidth > 0) contentWidth.toFloat() / textWidth else 1f
                textScaleY = 1f
            }
            Mode.Proportional -> {
                val fit = TextFit.proportional(textWidth.toFloat(), naturalHeight,
                    contentWidth.toFloat(), contentHeight.toFloat())
                textScaleX = fit; textScaleY = fit
            }
        }
        // Canvas scales the subsequent translation too; compensate so that
        // centered text remains centered after it is reduced to fit.
        val desiredLeft = paddingLeft + if (shouldAlignLeft) 0f else (contentWidth - textWidth * textScaleX) / 2f
        translateX = if (textScaleX > 0f) desiredLeft / textScaleX - textBounds.left else 0f
        val fontHeight = (fontMetrics.bottom - fontMetrics.top) * textScaleY
        val fontOffsetY = fontMetrics.top * textScaleY
        translateY = (contentHeight.toFloat() - fontHeight) / 2.0f - fontOffsetY + paddingTop
    }

    override fun onDraw(canvas: Canvas) {
        if (needsCalculateTransform) {
            calculateTransform(width, height)
            needsCalculateTransform = false
        }
        val paint = paint
        paint.color = currentTextColor
        canvas.withSave {
            translate(scrollX.toFloat(), scrollY.toFloat())
            scale(textScaleX, textScaleY, 0f, translateY)
            translate(translateX, translateY)
            drawText(text, 0f, 0f, paint)
        }
    }

    override fun getTextScaleX(): Float {
        return textScaleX
    }

    override fun getBaseline(): Int {
        return (-fontMetrics.top * textScaleY).roundToInt()
    }
}
