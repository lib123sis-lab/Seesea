/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.MotionEvent
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/** Shared thresholds for intercepting and finishing a single horizontal swipe. */
internal object CandidateStripGestures {

    const val MIN_DISTANCE_DP = 48
    const val MAX_DURATION_MS = 300
    const val MIN_VELOCITY_DP_PER_SECOND = 300f
    const val MAX_PREDICTIONS = 5

    /** -1 previous page, 1 next page, 0 below threshold. */
    fun pageDelta(
        dxPx: Float,
        dyPx: Float,
        durationMs: Long,
        velocityX: Float,
        density: Float,
    ): Int {
        if (durationMs !in 0..MAX_DURATION_MS) return 0
        if (abs(dxPx) <= abs(dyPx)) return 0
        val distance = abs(dxPx)
        // A flick that came back to its origin must not page in either direction.
        if (distance < MIN_DISTANCE_DP * density / 2) return 0
        val speed = abs(velocityX)
        if (distance < MIN_DISTANCE_DP * density &&
            speed < MIN_VELOCITY_DP_PER_SECOND * density
        ) return 0
        return if (dxPx < 0) 1 else -1
    }

    fun predictionLimit(total: Int): Int = total.coerceIn(0, MAX_PREDICTIONS)
}

/**
 * S4-4: one-line wiring helper. Attach with
 * `recyclerView.addOnItemTouchListener(CandidateStripSwipeListener(recyclerView) { pageCandidates(it) })`.
 * It only intercepts a clearly horizontal move, so taps and 500 ms long-press keep working.
 */
internal class CandidateStripSwipeListener(
    private val view: RecyclerView,
    private val enabled: () -> Boolean = { true },
    private val onPage: (Int) -> Unit,
) : RecyclerView.OnItemTouchListener {

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var tracking = false

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        if (!enabled() || e.pointerCount != 1) {
            tracking = false
            return false
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                downAt = e.eventTime
                tracking = true
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = e.x - downX
                val dy = e.y - downY
                val density = view.resources.displayMetrics.density
                if (abs(dx) >= CandidateStripGestures.MIN_DISTANCE_DP * density / 2 &&
                    abs(dx) > abs(dy)
                ) {
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
        if (!tracking) return
        if (!enabled() || e.pointerCount != 1 || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            tracking = false
            return
        }
        if (e.actionMasked != MotionEvent.ACTION_UP) return
        tracking = false
        val density = view.resources.displayMetrics.density
        val duration = (e.eventTime - downAt).coerceAtLeast(1L)
        val delta = CandidateStripGestures.pageDelta(
            dxPx = e.x - downX,
            dyPx = e.y - downY,
            durationMs = duration,
            velocityX = (e.x - downX) / (duration / 1000f),
            density = density,
        )
        if (delta != 0) onPage(delta)
    }

    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit
}
