// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.theme.ThemeManager
import android.content.Context
import androidx.core.view.doOnLayout
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.os.Build
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import kotlin.math.abs

internal class InkPad(
    context: Context,
    private val strokeFeedback: (View) -> Unit = { org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(it) },
    private val changed: () -> Unit
) : View(context) {
    private data class Stroke(val path: Path, val points: List<FloatArray>, val times: List<Long>)
    private val strokes = mutableListOf<Stroke>()
    private var path: Path? = null
    private var points: MutableList<FloatArray>? = null
    private var times: MutableList<Long>? = null
    private var pointer = -1
    private var pointerTool = MotionEvent.TOOL_TYPE_UNKNOWN
    private var stylusHovering = false
    /** The keyboard overlay supplies only keys that may receive a stationary tap. */
    var tapTargetAt: ((Float, Float) -> View?)? = null
    var backspace: InkBackspace? = null
    // A finger stroke transferred from a key replays its already acknowledged DOWN.
    var acknowledgedDown: Long? = null
    var onKeyTap: ((View) -> Unit)? = null
    private var pendingKeyTap: View? = null
    private val touchSlopSquared = ViewConfiguration.get(context).scaledTouchSlop.toFloat().let { it * it }
    private val density get() = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    init { setBackgroundColor(Color.WHITE); contentDescription = context.getString(R.string.i18n_input_inkpad_desc); clipToOutline = true }
    fun applyPalette(theme: org.fcitx.fcitx5.android.data.theme.Theme, sharedSurface: Boolean = false) {
        val glass = ThemeManager.glassActive
        val padBackground = if (glass) ColorUtils.setAlphaComponent(theme.keyBackgroundColor, 108)
            else theme.keyBackgroundColor
        // Only the theme's default ink needs contrast correction. Keep an explicit font color exact.
        paint.color = ThemeManager.prefs.fontInk(Color.TRANSPARENT).takeUnless { it == Color.TRANSPARENT }
            ?: readableInk(theme.keyTextColor, padBackground, theme.keyboardColor)
        background = if (glass || sharedSurface) null else GradientDrawable().apply {
            setColor(padBackground)
            cornerRadius = 16f * density
            setStroke(density.coerceAtLeast(1f).toInt(), theme.dividerColor)
        }
        invalidate() // Palette only: no coordinates, strokes or recognition callback change.
    }

    /**
     * F4: imported/custom themes may set keyTextColor close to (or fully transparent on) the pad
     * background. Fall back to the pre-theme black/white ink instead of drawing invisible strokes;
     * the backdrop follows the actual luminance, so dark themes stay readable too.
     */
    private fun readableInk(preferred: Int, background: Int, surface: Int): Int {
        val backdrop = if (Color.alpha(background) == 255) background
        else ColorUtils.compositeColors(background, surface)
        val fallback = if (ColorUtils.calculateLuminance(backdrop) > 0.5) Color.BLACK else Color.WHITE
        if (Color.alpha(preferred) == 0) return fallback
        val gap = abs(ColorUtils.calculateLuminance(preferred) - ColorUtils.calculateLuminance(backdrop))
        return if (gap < MIN_INK_LUMINANCE_GAP) fallback else preferred
    }
    fun snapshot(): List<Array<FloatArray>> = strokes.map { s -> s.points.map { it.clone() }.toTypedArray() }
    @androidx.annotation.VisibleForTesting
    fun overlayPauseMs() = OverlaySegmentation.pauseMs(strokes.takeLast(7).map {
        OverlaySegmentation.Stroke(emptyList(), it.times.firstOrNull() ?: 0L, it.times.lastOrNull() ?: 0L)
    })

    fun snapshotTimes(): List<LongArray> = if (strokes.all { it.times.size == it.points.size }) strokes.map { it.times.toLongArray() } else emptyList()

    /** Strokes with their wall-clock spans, for overlay-writing character segmentation. */
    fun overlayStrokes(): List<OverlaySegmentation.Stroke> = strokes.map { stroke ->
        OverlaySegmentation.Stroke(
            points = stroke.points.map { it.clone() },
            startMs = stroke.times.firstOrNull() ?: 0L,
            endMs = stroke.times.lastOrNull() ?: 0L,
        )
    }
    // Only retained by the current input session while temporarily switching keyboards.
    internal class Resume(val width: Int, val height: Int, val ink: List<Array<FloatArray>>,
                          val times: List<LongArray>, val segments: List<String>)
    fun pause(segments: List<String> = emptyList()): Resume? =
        if (!hasInk() && segments.isEmpty()) null else Resume(width, height, snapshot(), snapshotTimes(), segments)

    fun resume(saved: Resume) {
        if (saved.ink.isEmpty()) return
        doOnLayout {
            if (hasInk() || points != null || !isAttachedToWindow) return@doOnLayout
            val sx = width.toFloat() / saved.width.coerceAtLeast(1)
            val sy = height.toFloat() / saved.height.coerceAtLeast(1)
            saved.ink.forEachIndexed { index, line ->
                val samples = line.map { sample -> sample.clone().also { it[0] *= sx; it[1] *= sy } }
                strokes.add(Stroke(Path().also { rebuildPath(it, samples) }, samples,
                    saved.times.getOrNull(index)?.toList().orEmpty()))
            }
            changed()
            invalidate()
        }
    }

    fun hasInk() = strokes.isNotEmpty() && points == null
    fun clear() { strokes.clear(); cancelStroke(); changed(); invalidate() }
    fun undo() { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex); cancelStroke(); changed(); invalidate() }
    private fun cancelStroke() {
        path = null
        points = null
        times = null
        pointer = -1
        pointerTool = MotionEvent.TOOL_TYPE_UNKNOWN
        pendingKeyTap = null
    }
    private fun addPoint(x: Float, y: Float, time: Long) {
        pendingKeyTap?.let {
            val start = points!!.first()
            val dx = x - start[0] * density
            val dy = y - start[1] * density
            if (dx * dx + dy * dy > touchSlopSquared) {
                pendingKeyTap = null
            }
        }
        val px = x.coerceIn(0f, width.toFloat()); val py = y.coerceIn(0f, height.toFloat())
        val ink = points ?: return
        val clock = times ?: return
        if (InkGeometryState.compact(ink, clock)) path?.let { rebuildPath(it, ink) }
        ink.add(floatArrayOf(px / density, py / density))
        clock.add(time)
        path?.let { drawSample(it, ink, ink.lastIndex) }
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        strokes.forEach { canvas.drawPath(it.path, paint) }
        if (pendingKeyTap != null) return
        path?.let { canvas.drawPath(it, paint) }
        // The smoothed path ends halfway through the last segment. Follow the pen tip
        // during a stroke without adding synthetic points to the recognition input.
        val live = points ?: return
        if (live.size < 2) return
        val prev = live[live.lastIndex - 1]
        val last = live.last()
        canvas.drawLine((prev[0] + last[0]) * density / 2, (prev[1] + last[1]) * density / 2,
            last[0] * density, last[1] * density, paint)
    }
    // The bottom controls occlude a strip of the same logical page. Other InkPad users
    // leave the inset at zero and still scale with their actual container.
    var bottomInsetPx: Int = 0
    private val geometry = InkGeometryState()
    val pageHeightPx: Int get() = height + bottomInsetPx

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val (sx, sy) = geometry.resize(w, h, bottomInsetPx, density) ?: return
        strokes.forEach { stroke ->
            stroke.points.forEach { p -> p[0] *= sx; p[1] *= sy }
            rebuildPath(stroke.path, stroke.points)
        }
        // 落笔未结束时也按同一比例缩放，否则松手会把这一笔接到旧坐标系上。
        val live = points
        val livePath = path
        if (live != null && livePath != null) {
            live.forEach { p -> p[0] *= sx; p[1] *= sy }
            rebuildPath(livePath, live)
        }
        invalidate()
    }

    private fun rebuildPath(target: Path, normalizedPoints: List<FloatArray>) {
        target.reset()
        if (normalizedPoints.isEmpty()) return
        target.moveTo(normalizedPoints[0][0] * density, normalizedPoints[0][1] * density)
        for (i in 1 until normalizedPoints.size) drawSample(target, normalizedPoints, i)
        if (target !== path) finishPath(target, normalizedPoints.last())
    }

    // Smooth only the rendered curve. The recognition snapshot keeps actual samples.
    private fun drawSample(target: Path, ink: List<FloatArray>, i: Int) {
        val prev = ink[i - 1]
        val next = ink[i]
        target.quadTo(prev[0] * density, prev[1] * density,
            (prev[0] + next[0]) * density / 2, (prev[1] + next[1]) * density / 2)
    }
    private fun finishPath(target: Path, last: FloatArray) {
        target.lineTo(last[0] * density, last[1] * density)
    }
    private fun stylus(tool: Int) = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
    private fun startStroke(event: MotionEvent, index: Int) {
        cancelStroke()
        parent?.requestDisallowInterceptTouchEvent(true)
        pointer = event.getPointerId(index); pointerTool = event.getToolType(index)
        val x = event.getX(index).coerceIn(0f, width.toFloat())
        val y = event.getY(index).coerceIn(0f, height.toFloat())
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !stylus(pointerTool)) pendingKeyTap = tapTargetAt?.invoke(x, y)
        // Deliver pad strokes directly where supported. Android may otherwise
        // resample MOVE coordinates to the display frame before batching them.
        // Leave normal key presses and the keyboard overlay's handoff alone.
        if (event.actionMasked == MotionEvent.ACTION_DOWN && tapTargetAt == null && isAttachedToWindow) {
            requestUnbufferedDispatch(event)
        }
        if (acknowledgedDown != event.eventTime) strokeFeedback(pendingKeyTap ?: this)
        acknowledgedDown = null
        path = Path().apply { moveTo(x, y); lineTo(x + .1f, y) }
        points = mutableListOf(floatArrayOf(x / density, y / density))
        times = mutableListOf(event.eventTime); changed()
    }
    private fun appendEvent(event: MotionEvent, index: Int) {
        for (h in 0 until event.historySize) addPoint(event.getHistoricalX(index, h), event.getHistoricalY(index, h), event.getHistoricalEventTime(h))
        addPoint(event.getX(index), event.getY(index), event.eventTime)
    }
    // Another pointer may land or lift between MOVE events. Its notification
    // also carries the active pen position, sometimes the only sample at a turn.
    private fun appendActive(event: MotionEvent) {
        if (pointer < 0 || points == null) return
        val index = event.findPointerIndex(pointer)
        if (index < 0) return
        if (isPalm(event, index)) {
            cancelStroke()
            changed()
        } else appendEvent(event, index)
    }

    private fun isPalm(event: MotionEvent, index: Int): Boolean =
        event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER &&
            InkGeometryState.palm(event.getTouchMajor(index), event.getTouchMinor(index), density)

    private fun finishStroke(event: MotionEvent, index: Int) {
        val canceled = isPalm(event, index) || Build.VERSION.SDK_INT >= 33 && (event.flags and MotionEvent.FLAG_CANCELED) != 0
        var tappedKey: View? = null
        if (!canceled && points != null) {
            appendEvent(event, index)
            tappedKey = pendingKeyTap
            if (tappedKey == null) {
                finishPath(path!!, points!!.last())
                strokes.add(Stroke(path!!, points!!.toList(), times!!.toList()))
            }
        }
        cancelStroke()
        if (tappedKey != null) onKeyTap?.invoke(tappedKey)
        changed()
        if (!canceled && tappedKey == null) performClick()
    }
    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (event.pointerCount > 0 && stylus(event.getToolType(0))) {
            stylusHovering = event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        }
        return super.onHoverEvent(event)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        backspace?.let { key ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                val target = tapTargetAt?.invoke(event.x, event.y)
                if (target != null && target.id == R.id.button_backspace) {
                    // With no ink, let the keyboard below own the entire native gesture.
                    if (!hasInk()) return false
                    strokeFeedback(target)
                    return key.touch(event)
                }
            } else if (key.tracking) return key.touch(event)
        }
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Hardware hover marks pen proximity; ordinary finger writing remains available otherwise.
                if ((stylusHovering && !stylus(event.getToolType(index))) || isPalm(event, index)) return true
                startStroke(event, index)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // A pen can arrive after a palm/finger pointer. Discard that unfinished touch,
                // then keep tracking the pen even when the other pointer remains down.
                if (stylus(event.getToolType(index)) && !stylus(pointerTool)) startStroke(event, index)
                else if (pendingKeyTap != null) {
                    cancelStroke()
                    changed()
                } else appendActive(event)
            }
            MotionEvent.ACTION_MOVE -> appendActive(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(index) == pointer) finishStroke(event, index)
                else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) appendActive(event)
            }
            MotionEvent.ACTION_CANCEL -> { cancelStroke(); stylusHovering = false; changed() }
        }
        invalidate(); return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onDetachedFromWindow() { stylusHovering = false; clear(); super.onDetachedFromWindow() }

    private companion object {
        /** Roughly the 3:1 contrast boundary; below it ink and pad read as one surface. */
        const val MIN_INK_LUMINANCE_GAP = 0.25
    }
}
