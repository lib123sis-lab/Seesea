/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import org.fcitx.fcitx5.android.R
import splitties.dimensions.dp
import timber.log.Timber
import kotlin.math.roundToInt

/**
 * G26: the grab strip that resizes the keyboard by dragging its top edge.
 *
 * It is a band below the candidate bar and above the keys, inset [EDGE_GUARD_DP] from both window
 * edges. The band owns its own touch region, so taps on candidate chips continue to reach the
 * candidate bar.
 *
 * A gesture that never crosses the slop is a click and changes nothing; a gesture that does cross
 * it resizes the keyboard and reports the final multiplier once, so the caller persists one value
 * per gesture instead of one per frame.
 */
class KeyboardHeightDragHandle(
    context: Context,
    /** Current theme colour of the pill; read on every draw so a theme switch needs no rebind. */
    private val colorProvider: () -> Int,
    /** Height the keyboard would have at multiplier 1.0, i.e. the scale the drag multiplies. */
    private val baselineHeightPx: () -> Int,
    /** Multiplier currently applied, used as the anchor of a new gesture. */
    private val currentRatio: () -> Float,
    /** Live multiplier while the finger moves; called at most once per [EMIT_INTERVAL]. */
    private val onRatioChanged: (Float) -> Unit,
    /** Final multiplier when the finger lifts; this is the value that gets persisted. */
    private val onRatioCommitted: (Float) -> Unit,
    private val onRatioCancelled: () -> Unit,
) : View(context) {

    companion object {
        /**
         * Height of the grab band. The bar itself is only 48 dp tall and its chips fill it, so the
         * band stays a fraction of the bar instead of eating a whole chip row.
         */
        const val STRIP_HEIGHT_DP = 10

        private const val PILL_WIDTH_DP = 44

        /** Extra width while dragging, so the pill reads as "grabbed" without a bounce animation. */
        private const val DRAG_PILL_WIDTH_DP = 56

        /**
         * v5.1 A2 / M-39: the grab band is inset by this much on both sides, so the system
         * back-gesture areas at the window edges stay untouched. InputView applies the inset
         * through start/end margins instead of hit-testing inside a full-width view.
         */
        const val EDGE_GUARD_DP = 20

        /** §13 M-39：12dp 死区——短于它的手势是点按，不改高度。 */
        const val DEADZONE_DP = 12
        private const val PILL_HEIGHT_DP = 3
        private const val IDLE_ALPHA = 0.35f
        private const val DRAG_ALPHA = 0.75f

        /** Same spacing as [KeyboardHeightDragPolicy.EMIT_INTERVAL_MS]. */
        private const val EMIT_INTERVAL = KeyboardHeightDragPolicy.EMIT_INTERVAL_MS
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal var showPill = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Where the finger was when this gesture started changing the height. */
    private var anchorY = 0f
    private var dragBaselineHeightPx = 0
    private var anchorRatio = KeyboardHeightDragPolicy.DEFAULT_RATIO
    private var lastEmittedRatio = KeyboardHeightDragPolicy.DEFAULT_RATIO
    private var lastEmitAt = 0L
    private var dragging = false

    /** §13 M-39：本手势内横向位移更大，判定为锁向，后续不再改高度。 */
    private var lockedHorizontal = false
    private var anchorX = 0f

    init {
        isClickable = true
        contentDescription = context.getString(R.string.keyboard_height_drag_handle)
        // M-39: TalkBack cannot perform the drag gesture, so expose two explicit stepper actions.
        // Each one commits a whole-percent value through the same path as a released drag.
        ViewCompat.addAccessibilityAction(
            this, context.getString(R.string.keyboard_height_drag_grow)
        ) { _, _ -> stepForAccessibility(1) }
        ViewCompat.addAccessibilityAction(
            this, context.getString(R.string.keyboard_height_drag_shrink)
        ) { _, _ -> stepForAccessibility(-1) }
    }

    /** M-39: log the real inset applied by InputView so runtime evidence does not guess it. */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) Timber.d(
            "height handle inset l=%d t=%d r=%d b=%d w=%d", left, top, right, bottom, width
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showPill || !isEnabled) return
        val pillWidth = dp(if (dragging) DRAG_PILL_WIDTH_DP else PILL_WIDTH_DP).toFloat()
        val pillHeight = dp(PILL_HEIGHT_DP).toFloat()
        val centerX = width / 2f
        val centerY = height / 2f
        paint.color = colorProvider()
        paint.alpha = ((if (dragging) DRAG_ALPHA else IDLE_ALPHA) * 255).toInt()
        canvas.drawRoundRect(
            centerX - pillWidth / 2f, centerY - pillHeight / 2f,
            centerX + pillWidth / 2f, centerY + pillHeight / 2f,
            pillHeight / 2f, pillHeight / 2f, paint
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled && event.actionMasked != MotionEvent.ACTION_CANCEL) return false
        // The bar and the keyboard are not scrollable, but a host application's gesture handling
        // must not steal the drag once it has started inside the keyboard.
        val parent = parent
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // v5.1 A2 / M-39: InputView lays this band out [EDGE_GUARD_DP] inside both
                // window edges, so no touch inside the view can reach the back-gesture area.
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = false
                lockedHorizontal = false
                isPressed = true
                anchorX = event.rawX
                anchorY = event.rawY
                anchorRatio = KeyboardHeightDragPolicy.sanitize(currentRatio())
                lastEmittedRatio = anchorRatio
                lastEmitAt = 0L
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - anchorY
                val dx = event.rawX - anchorX
                if (!dragging) {
                    // §13 M-39：12dp 死区，未越过前一律不改高度。
                    val deadzone = dp(DEADZONE_DP)
                    if (kotlin.math.abs(dy) < deadzone) return true
                    // §13 M-39：只允许纵向——横向位移更大就锁向，本次手势不再改高度。
                    if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        lockedHorizontal = true
                        timber.log.Timber.d(
                            "height handle lock horizontal dx=%.1f dy=%.1f", dx, dy
                        )
                        return true
                    }
                    if (lockedHorizontal) return true
                    // Re-anchor on the crossing point so the edge does not jump down by the slop
                    // distance the moment the gesture is recognised.
                    dragging = true
                    dragBaselineHeightPx = baselineHeightPx()
                    anchorY = event.rawY
                    anchorRatio = KeyboardHeightDragPolicy.sanitize(currentRatio())
                    lastEmittedRatio = anchorRatio
                    invalidate()
                    return true
                }
                if (lockedHorizontal) return true
                val ratio = KeyboardHeightDragPolicy.ratioAfterDrag(
                    anchorRatio, event.rawY - anchorY, dragBaselineHeightPx
                )
                emit(ratio, force = false)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isPressed = false
                if (dragging) {
                    val ratio = KeyboardHeightDragPolicy.ratioAfterDrag(
                        anchorRatio, event.rawY - anchorY, dragBaselineHeightPx
                    )
                    // The throttled move stream may have dropped the final pixels, so the release
                    // always emits the exact value the finger ended on.
                    // v5.1 A2: persist a whole-percent step, never the raw pixel ratio.
                    val committed = KeyboardHeightDragPolicy.quantizeForCommit(ratio)
                    emit(committed, force = true)
                    onRatioCommitted(committed)
                } else {
                    // §13 M-39：没越过死区（或已锁向）的手势只算点按。
                    timber.log.Timber.d(
                        "height handle deadzone h=%d locked=%b", height, lockedHorizontal
                    )
                    performClick()
                }
                dragging = false
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isPressed = false
                if (dragging) onRatioCancelled()
                dragging = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Tapping the strip does nothing but must stay a valid click for accessibility services. */
    override fun performClick(): Boolean = super.performClick()

    /**
     * M-39: one accessibility step, committed exactly like a released drag. Returns whether the
     * action was handled; the ratio range itself is enforced by [KeyboardHeightDragPolicy].
     */
    private fun stepForAccessibility(direction: Int): Boolean {
        if (!isEnabled || dragging) return false
        val current = KeyboardHeightDragPolicy.sanitize(currentRatio())
        val next = KeyboardHeightDragPolicy.stepRatio(current, direction)
        if (next == current) return true
        Timber.d(
            "height handle accessibility step direction=%d current=%.2f next=%.2f",
            direction, current, next
        )
        onRatioCommitted(next)
        announceForAccessibility(
            context.getString(
                R.string.keyboard_height_drag_state, (next * 100f).roundToInt()
            )
        )
        return true
    }

    private fun emit(ratio: Float, force: Boolean) {
        if (!force) {
            // One layout per frame: the keyboard height is a layout param, and requesting it more
            // often than the frame rate only queues work the layout pass has to coalesce anyway.
            val now = SystemClock.uptimeMillis()
            if (now - lastEmitAt < EMIT_INTERVAL) return
            if (ratio == lastEmittedRatio) return
            lastEmitAt = now
        } else {
            lastEmitAt = SystemClock.uptimeMillis()
        }
        lastEmittedRatio = ratio
        onRatioChanged(ratio)
    }
}
