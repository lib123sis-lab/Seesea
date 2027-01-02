/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.util.TypedValue
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.withSave
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import splitties.dimensions.dp
import kotlin.math.roundToInt

/** Paint only in an existing bottom label's slot or in free space below the original content. */
internal class ShortcutDrawing(private val key: KeyView, val hint: KeyHint) {
    private val alt = (key as? AltTextKeyView)?.altText
    private val gap = key.dp(2)
    private val defaultSize = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, ALT_TEXT_SIZE_SP * ThemeManager.prefs.textScale, key.resources.displayMetrics
    )
    private val icon = if (hint.icon == 0) null else key.context.getDrawable(hint.icon)?.mutate()
    private val bounds = Rect()
    private val paint = if (icon != null) null else Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val face = AppearanceFonts.baseTypeface(key.context, ThemeManager.prefs.keyboardFontFamily.getValue())
        typeface = GlyphFallbackTypeface.resolve(hint.text, Typeface.create(face, Typeface.BOLD))
    }

    private fun contentBottom(layout: KeyAppearanceLayout): Int {
        val main = layout.getChildAt(0)
        // The image/text column fills the whole key. Its visible children can change while typing.
        if (key is ImageTextKeyView) return main.top + maxOf(
            if (key.img.visibility == View.VISIBLE) key.img.bottom else 0,
            if (key.mainText.visibility == View.VISIBLE) key.mainText.bottom else 0
        )
        return maxOf(main.bottom, alt?.bottom ?: 0)
    }

    fun draw(canvas: Canvas, layout: KeyAppearanceLayout, slot: View?): Boolean {
        val size = alt?.textSize ?: defaultSize
        val width = layout.width - 2 * (key.hMargin + gap)
        val bottom = if (slot != null) slot.bottom else {
            // With borders off the space and return keys have smaller, inset surfaces.
            val surface = layout.background
            val inset = if (surface is InsetDrawable && surface.getPadding(bounds))
                maxOf(key.vMargin, bounds.bottom) else key.vMargin
            layout.height - inset - gap
        }
        val top = slot?.top ?: contentBottom(layout)
        val side = minOf(size.roundToInt(), width, bottom - top)
        if (side <= 0 || side < size * .75f) return false
        val color = alt?.currentTextColor ?: when (key) {
            is TextKeyView -> key.mainText.currentTextColor
            is ImageKeyView -> key.img.imageTintList?.defaultColor ?: key.theme.altKeyTextColor
            else -> key.theme.altKeyTextColor
        }
        val cx = layout.width * .5f
        val cy = if (slot != null) (top + bottom) * .5f else bottom - side * .5f
        if (icon != null) {
            val left = (cx - side * .5f).roundToInt()
            val y = (cy - side * .5f).roundToInt()
            icon.setBounds(left, y, left + side, y + side)
            icon.setTint(color)
            icon.draw(canvas)
        } else {
            val textPaint = paint ?: return false
            textPaint.color = color
            textPaint.textSize = side.toFloat()
            textPaint.getTextBounds(hint.text, 0, hint.text.length, bounds)
            if (bounds.isEmpty) return false
            val fit = minOf(1f, width.toFloat() / bounds.width(), side.toFloat() / bounds.height())
            if (fit < .75f) return false
            canvas.withSave {
                translate(cx, cy)
                scale(fit, fit)
                drawText(hint.text, -bounds.exactCenterX(), -bounds.exactCenterY(), textPaint)
            }
        }
        return true
    }
}

/** The decorative child of a key has no visible contents at an exact zero width. */
internal class KeyAppearanceLayout(context: Context) : ConstraintLayout(context) {
    var capStyle: KeycapStyle? = null

    override fun dispatchDraw(canvas: Canvas) {
        val style = capStyle
        val key = parent as? KeyView
        if (style == null || key == null || (!style.circle && style.profile != KeycapProfile.MECHANICAL)) {
            super.dispatchDraw(canvas)
            return
        }
        val save = canvas.save()
        if (style.circle) {
            val inner = (height - 2 * key.vMargin).coerceAtLeast(1)
            val scale = (((width - 2 * key.hMargin).toFloat() / inner) * 1.08f).coerceIn(.5f, 1f)
            canvas.scale(scale, scale, width * .5f, height * .5f)
        } else {
            val step = dp(if (style.option(0)) 1f else 2f)
            canvas.translate(0f, if (isPressed) step else -step)
        }
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
    }

    var shortcut: ShortcutDrawing? = null
    private var deferred = false
    var bottomPunctuation = false
    var topRightPunctuation = false
    private var placedBottomPunctuation = false
    private var placedTopRightPunctuation = false
    private var hadDirectMeasurement = false

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val mark = shortcut
        if (mark != null) {
            // Keep both labels VISIBLE and measured, even when drawing over the lower punctuation.
            // The original text still follows punctuation updates, ready for the binding to clear.
            if (bottomPunctuation && child === getChildAt(1) && !mark.hint.keepNumber &&
                mark.draw(canvas, this, child)) return false
            if ((topRightPunctuation || childCount == 1) && child === getChildAt(0)) {
                mark.draw(canvas, this, null)
            }
        }
        if (capStyle?.cornerLegend == true && child === getChildAt(0) &&
            child is android.widget.TextView && child.text.length == 1 && child.text[0].isLetter()) {
            val key = parent as? KeyView
            val dx = (key?.hMargin ?: 0) + dp(5) - child.left
            val dy = (key?.vMargin ?: 0) + dp(2) - child.top
            val save = canvas.save()
            canvas.translate(minOf(0, dx).toFloat(), minOf(0, dy).toFloat())
            val result = super.drawChild(canvas, child, drawingTime)
            canvas.restoreToCount(save)
            return result
        }
        return super.drawChild(canvas, child, drawingTime)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val probe = org.fcitx.fcitx5.android.input.G61MeasureProbe
        if (!org.fcitx.fcitx5.android.BuildConfig.DEBUG || !probe.inKey()) {
            measureAppearance(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val wall = probe.wall()
        val cpu = probe.cpu()
        measureAppearance(widthMeasureSpec, heightMeasureSpec)
        probe.appearanceEnd(childCount, widthMeasureSpec, heightMeasureSpec, wall, cpu)
    }

    private fun measureAppearance(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (widthMeasureSpec == MeasureSpec.EXACTLY && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            deferred = true
            placedBottomPunctuation = false
            placedTopRightPunctuation = false
            setMeasuredDimension(0, MeasureSpec.getSize(heightMeasureSpec))
            return
        }
        val direct = (bottomPunctuation || topRightPunctuation) &&
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
            childCount == 2 && getChildAt(0).visibility == VISIBLE && getChildAt(1).visibility == VISIBLE &&
            measurePunctuation(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec), topRightPunctuation)
        placedBottomPunctuation = direct && bottomPunctuation
        placedTopRightPunctuation = direct && topRightPunctuation
        if (direct) return
        if (deferred || hadDirectMeasurement) {
            deferred = false
            hadDirectMeasurement = false
            // A deferred or direct measurement may have left the constraint graph out of date.
            forceLayout()
            for (index in 0 until childCount) getChildAt(index).forceLayout()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (deferred && left == right) return
        if (placedBottomPunctuation || placedTopRightPunctuation) {
            layoutPunctuation(placedTopRightPunctuation)
        } else {
            super.onLayout(changed, left, top, right, bottom)
        }
    }

    private fun measurePunctuation(width: Int, height: Int, topRight: Boolean): Boolean {
        val main = getChildAt(0)
        val alt = getChildAt(1)
        val mainParams = main.layoutParams as LayoutParams
        val altParams = alt.layoutParams as LayoutParams
        val innerWidth = width - paddingLeft - paddingRight
        val innerHeight = height - paddingTop - paddingBottom
        val altWidth = innerWidth - altParams.leftMargin - altParams.rightMargin
        if (innerWidth <= 0 || innerHeight <= 0 || altWidth <= 0) return false
        val altHeight = if (topRight) innerHeight - altParams.topMargin else innerHeight
        if (altHeight <= 0) return false
        hadDirectMeasurement = true
        alt.measure(MeasureSpec.makeMeasureSpec(altWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(altHeight, MeasureSpec.AT_MOST))
        val mainHeight = if (topRight) innerHeight - mainParams.topMargin
            else innerHeight - altParams.bottomMargin - alt.measuredHeight - mainParams.topMargin
        if (mainHeight <= 0 || alt.measuredWidth >= altWidth || alt.measuredHeight >= altHeight) return false
        main.measure(MeasureSpec.makeMeasureSpec(innerWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(mainHeight, MeasureSpec.AT_MOST))
        if (main.measuredWidth >= innerWidth || main.measuredHeight >= mainHeight) return false
        setMeasuredDimension(width, height)
        return true
    }

    private fun layoutPunctuation(topRight: Boolean) {
        val main = getChildAt(0)
        val alt = getChildAt(1)
        val mainParams = main.layoutParams as LayoutParams
        val altParams = alt.layoutParams as LayoutParams
        val innerWidth = width - paddingLeft - paddingRight
        val altWidth = innerWidth - altParams.leftMargin - altParams.rightMargin
        val bottomEdge = height - paddingBottom
        val altTop = if (topRight) paddingTop + altParams.topMargin
            else bottomEdge - altParams.bottomMargin - alt.measuredHeight
        val mainStart = paddingTop + mainParams.topMargin
        val mainBottom = if (topRight) bottomEdge else altTop
        val mainTop = mainStart + ((mainBottom - mainStart - main.measuredHeight) * 0.5f).roundToInt()
        val mainLeft = paddingLeft + ((innerWidth - main.measuredWidth) * 0.5f).roundToInt()
        val altSlack = altWidth - alt.measuredWidth
        val altLeft = paddingLeft + altParams.leftMargin +
            (if (topRight) altSlack else (altSlack * 0.5f).roundToInt())
        main.layout(mainLeft, mainTop, mainLeft + main.measuredWidth, mainTop + main.measuredHeight)
        alt.layout(altLeft, altTop, altLeft + alt.measuredWidth, altTop + alt.measuredHeight)
    }
}
