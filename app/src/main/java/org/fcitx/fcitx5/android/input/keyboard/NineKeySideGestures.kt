// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.abs
import timber.log.Timber

/** Tracks pointer ownership for the side rail, without mutating decoder state. */
internal class NineKeySideGestures(
    private val host: LinearLayout,
    private val swipeThreshold: Int,
    private val segmentSwipeThreshold: Int,
    private val edgeDragWidth: Int,
    private val onExpand: () -> Unit,
    private val onCollapse: () -> Unit,
    private val moveSegmentation: (Int) -> Unit,
    private val widthDp: () -> Int,
    private val resize: (Int) -> Unit,
    private val saveWidth: () -> Unit,
    private val targets: () -> List<Pair<String, () -> Unit>>,
) {
    private var swipeConsumed = false
    private var downY = 0f
    private var syllableTapDownY = 0f
    private var syllableTapConsumed = false
    private var downAt = 0L
    private var resizing = false
    private var resizeStartX = 0f
    private var resizeStartWidth = 0

    fun attachSwipe(view: View, segmentSwipe: Boolean = false) {
        val threshold = if (segmentSwipe) segmentSwipeThreshold else swipeThreshold
        view.setOnTouchListener { touched, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.y
                    downAt = SystemClock.uptimeMillis()
                    swipeConsumed = false
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!swipeConsumed && abs(event.y - downY) > threshold) {
                        swipeConsumed = true
                        touched.isPressed = false
                        touched.cancelLongPress()
                        val delta = if (event.y > downY) 1 else -1
                        if (segmentSwipe) {
                            moveSegmentation(delta)
                        } else if (delta > 0) {
                            onExpand()
                        } else {
                            onCollapse()
                        }
                    }
                    swipeConsumed
                }

                MotionEvent.ACTION_UP -> {
                    val swipe = swipeConsumed
                    swipeConsumed = false
                    // A long hold without enough movement is not a swipe; let the click run.
                    if (!swipe && SystemClock.uptimeMillis() - downAt > 600L) {
                        touched.isPressed = false
                    }
                    swipe
                }

                MotionEvent.ACTION_CANCEL -> {
                    swipeConsumed = false
                    false
                }

                else -> false
            }
        }
    }

    /**
     * L5: a 4–6dp hot zone on the right edge resizes the column continuously between 48 and
     * 56dp. Child rows never see these touches; the parent keyboard is expected to re-layout
     * its digit rows from [requestedWidthDp].
     */
    fun intercept(ev: MotionEvent): Boolean {
        val syllableTaps = targets()
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && ev.x >= host.width - edgeDragWidth) {
            resizing = true
            // Both direct and forwarded touches use the column's local, unscaled dp grid.
            resizeStartX = ev.x
            resizeStartWidth = widthDp()
            return true
        }
        // 编辑态音节候选：拦下 DOWN，由本栏统一处理「点=替换、竖滑=展开/收起」。
        if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
            syllableTaps.isNotEmpty()
        ) {
            syllableTapDownY = ev.y
            syllableTapConsumed = false
            Timber.d("ninekey side column down y=%.1f slots=%d", ev.y, syllableTaps.size)
            return true
        }
        return false
    }

    fun touch(ev: MotionEvent): Boolean {
        val syllableTaps = targets()
        if (!resizing && syllableTaps.isNotEmpty()) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    syllableTapDownY = ev.y
                    syllableTapConsumed = false
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!syllableTapConsumed && abs(ev.y - syllableTapDownY) > swipeThreshold) {
                        syllableTapConsumed = true
                        if (ev.y > syllableTapDownY) onExpand() else onCollapse()
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    if (!syllableTapConsumed) {
                        val index = syllableSlotAt(ev.y, syllableTaps.size)
                        val item = syllableTaps.getOrNull(index)
                        Timber.d(
                            "ninekey side column tap y=%.1f slot=%d text=%s",
                            ev.y, index, item?.first
                        )
                        item?.second?.invoke()
                    }
                    syllableTapConsumed = false
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    syllableTapConsumed = false
                    return true
                }
            }
            return true
        }
        if (!resizing) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val deltaDp = ((ev.x - resizeStartX) / host.resources.displayMetrics.density).toInt()
                resize(resizeStartWidth + deltaDp)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                resizing = false
                // Persist the final 1dp-grid value; the setter already clamps to 48–56dp.
                saveWidth()
            }
        }
        return true
    }

    /** 编辑态槽位命中：按 child 的实际矩形（含 top/bottom margin 之外的行高）算索引。 */
    private fun syllableSlotAt(y: Float, count: Int): Int {
        for (index in 0 until count) {
            val child = host.getChildAt(index) ?: continue
            if (y >= child.top && y < child.bottom) return index
        }
        return -1
    }
}
