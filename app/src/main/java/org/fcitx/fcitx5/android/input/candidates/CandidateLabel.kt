// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.barInk
import org.fcitx.fcitx5.android.data.theme.barWash
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil

/** Fit the actual label inside its row, even for fonts with extreme vertical metrics. */
@SuppressLint("AppCompatCustomView")
internal class CandidateLabel(context: Context) : TextView(context) {
    private val bounds = Rect()
    private var original: Typeface? = null
    private var fallback = false
    private var lastValue: String? = null
    private var lastHeight = 0
    private var lastSize = 0f
    private var lastFace: Typeface? = null
    private var notes: List<CandidateAnnotation> = emptyList()
    private var notePaint: Paint? = null
    private var noteHeight = 0
    private var noteStart = 0
    private var noteEnd = Int.MAX_VALUE

    init { includeFontPadding = false }

    /** Floating candidates have separate numbered prefixes and engine comments. */
    fun annotateRange(start: Int, end: Int) {
        if (noteStart == start && noteEnd == end) return
        noteStart = start
        noteEnd = end
        refreshPinyin()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CandidatePinyin.attach(this)
        refreshPinyin()
    }

    override fun onDetachedFromWindow() {
        CandidatePinyin.detach(this)
        super.onDetachedFromWindow()
    }

    internal fun refreshPinyin() {
        lastValue = null
        notes = emptyList()
        noteHeight = 0
        requestLayout()
        invalidate()
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        // Fixed-width cells can replace their text without a new layout pass.
        if (isAttachedToWindow && CandidatePinyin.visible()) refreshPinyin()
    }

    private fun prepareNotes(value: String) {
        notes = emptyList()
        noteHeight = 0
        if (!CandidatePinyin.visible()) return
        val end = minOf(noteEnd, value.length)
        if (noteStart >= end) return
        val word = value.substring(noteStart, end)
        if (word.none { it >= '\u3400' || it == '〇' }) return
        notes = CandidateAnnotation.align(word, CandidateReadings.of(word), noteStart)
        if (notes.isEmpty()) return
        val ink = notePaint ?: Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }.also { notePaint = it }
        ink.textSize = textSize * .52f
        noteHeight = ceil(ink.descent() - ink.ascent() + textSize * .04f).toInt()
    }

    // Flexbox may remeasure a recycled chip at the previous word's width.
    // Reserve enough width for a short label even when fallback glyphs differ.
    private fun measureLabel(widthSpec: Int, heightSpec: Int, value: String) {
        val available = MeasureSpec.getSize(widthSpec) - compoundPaddingLeft - compoundPaddingRight
        val natural = if (available > 0 && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED &&
            value.length in 1..4 && value.all { it in '㐀'..'鿿' })
            paint.measureText(value) / textScaleX.coerceAtLeast(.01f) else 0f
        val fit = if (natural > available && available > 1) ((available - 1) / natural).coerceIn(.5f, 1f) else 1f
        if (textScaleX != fit) textScaleX = fit
        super.onMeasure(widthSpec, heightSpec)
        if (noteHeight > 0) {
            val needed = (layout?.height ?: lineHeight) + noteHeight + compoundPaddingTop + compoundPaddingBottom
            setMeasuredDimension(measuredWidthAndState, resolveSize(maxOf(needed, measuredHeight), heightSpec))
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val value = text.toString()
        if (value == lastValue && lastHeight == heightMeasureSpec &&
            lastSize == textSize && lastFace === typeface) {
            measureLabel(widthMeasureSpec, heightMeasureSpec, value)
            return
        }
        if (fallback && typeface === lastFace) {
            typeface = original
        }
        fallback = false
        val face = typeface
        if (face != null && face != Typeface.DEFAULT && value.isNotBlank()) {
            paint.getTextBounds(value, 0, value.length, bounds)
            val limit = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
            val metrics = paint.fontMetricsInt
            if (bounds.isEmpty || paint.measureText(value) <= 0f ||
                (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED && limit > 0 &&
                    metrics.descent - metrics.ascent > limit &&
                    (bounds.height() > limit || -bounds.top > (limit - metrics.ascent - metrics.descent) / 2 ||
                        bounds.bottom > (limit + metrics.ascent + metrics.descent) / 2))) {
                original = face
                typeface = Typeface.defaultFromStyle(face.style)
                fallback = true
            }
        }
        prepareNotes(value)
        lastValue = value
        lastHeight = heightMeasureSpec
        lastSize = textSize
        lastFace = typeface
        measureLabel(widthMeasureSpec, heightMeasureSpec, value)
    }

    private var contrastPaint: Paint? = null

    fun applyCandidateInk(theme: Theme) {
        val defaultInk = theme.barInk
        val ink = ThemeManager.prefs.fontInk(defaultInk)
        setTextColor(ink)
        val base = ColorUtils.setAlphaComponent(theme.barColor, 255)
        // Keep the explicit ink and protect just the label, including its reading.
        contrastPaint = if (ink != defaultInk && ColorUtils.calculateContrast(ink, base) < 4.5) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.barWash(0f, ink) }
        } else null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        contrastPaint?.let { fill ->
            val gap = resources.displayMetrics.density
            if (text.isNotEmpty() && width > 2 * gap && height > 2 * gap) {
                canvas.drawRoundRect(gap, gap, width - gap, height - gap, 8 * gap, 8 * gap, fill)
            }
        }
        val line = layout
        val ink = notePaint
        if (ink == null || notes.isEmpty() || line == null || line.lineCount != 1 ||
            noteHeight == 0 || text.toString() != lastValue) {
            super.onDraw(canvas)
            return
        }
        // Keep the same single-line TextView, chip widths and selection indices.
        // Position each tone above its shaped glyph, including in mixed-script words.
        val room = (height - compoundPaddingTop - compoundPaddingBottom).coerceAtLeast(1)
        val block = line.height + noteHeight
        val scale = minOf(1f, room.toFloat() / block)
        val top = compoundPaddingTop + (room - block * scale) / 2f
        val visibleEnd = if (line.getEllipsisCount(0) > 0) line.getEllipsisStart(0) else line.getLineEnd(0)
        val checkpoint = canvas.save()
        canvas.translate(0f, top)
        canvas.scale(scale, scale, width * .5f, 0f)
        ink.color = currentTextColor
        for (note in notes) {
            if (note.end > visibleEnd) break
            val left = line.getPrimaryHorizontal(note.start)
            val right = line.getPrimaryHorizontal(note.end)
            val space = abs(right - left) - ink.textSize * .12f
            if (space <= 0f) continue
            ink.textScaleX = 1f
            ink.textScaleX = minOf(1f, space / ink.measureText(note.syllable).coerceAtLeast(1f))
            canvas.drawText(note.syllable, compoundPaddingLeft + (left + right) * .5f, -ink.ascent(), ink)
        }
        canvas.translate(0f, (noteHeight + line.getLineBaseline(0) - baseline).toFloat())
        super.onDraw(canvas)
        canvas.restoreToCount(checkpoint)
    }
}
