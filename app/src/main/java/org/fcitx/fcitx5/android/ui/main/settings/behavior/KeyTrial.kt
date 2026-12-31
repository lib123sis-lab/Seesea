// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyDefaults
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.fcitx.fcitx5.android.data.keycustom.TapSequence
import org.fcitx.fcitx5.android.input.bar.BarGesturePolicy
import org.fcitx.fcitx5.android.input.keyboard.KeyGesturePolicy
import org.fcitx.fcitx5.android.input.keyboard.SlideHoldGate
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure input to the editor. Only the live IME dispatches actions to a host. */
internal class KeyPreviewGesture(private val holdMs: Long) {
    companion object {
        // Every direction is available on the first edit, even before a binding exists.
        private val directions = KeyGesture.entries.toSet()

        fun direction(
            key: KeyRef, dx: Float, dy: Float, density: Float, slop: Int,
            bindings: Set<KeyGesture> = directions
        ): KeyGesture? {
            if (key.layout == "bar" || key.layout == "handwriting" || key.id == "side") {
                return BarGesturePolicy.direction(dx, dy, BarGesturePolicy.threshold(slop, density), bindings, density)
            }
            return KeyGesturePolicy.direction(dx, dy, density, key.id == "space" || key.id == "back", bindings)
        }
    }

    private var pendingTap: KeySlot? = null
    private var lastUp = 0L
    private var moved = false
    private var peakX = 0f
    private var peakY = 0f
    private var count = 0
    private var locked = false
    private var slide: SlideHoldGate? = null

    private fun continues(key: KeyRef, time: Long) =
        pendingTap?.key == key && time - lastUp in 0L..TapSequence.INTERVAL_MS

    // The same key can still be recording a new, arbitrarily long shortcut. A different
    // key must settle the old one first, even when the main thread delayed its timer.
    fun finishBeforeDown(key: KeyRef, time: Long): KeySlot? =
        if (continues(key, time)) null else takeTap()

    fun takeTap(): KeySlot? = pendingTap?.also { reset() }

    fun down(key: KeyRef, time: Long, density: Float) {
        if (!continues(key, time)) count = 0
        pendingTap = null
        moved = false
        peakX = 0f
        peakY = 0f
        locked = false
        slide = if (KeyDefaults.canSlideToClear(key)) {
            SlideHoldGate(density).apply { down(0f, 0f, time) }
        } else null
    }

    fun reset() {
        pendingTap = null
        count = 0
        slide = null
    }

    fun move(dx: Float, dy: Float, elapsed: Long, time: Long, slop: Int) {
        // An event can contain the first movement and arrive after the hold timeout.
        // Only a sample still inside the tap area can establish a stationary hold.
        val distance = dx * dx + dy * dy
        if (distance > slop * slop) {
            moved = true
            if (distance >= peakX * peakX + peakY * peakY) {
                peakX = dx
                peakY = dy
            }
        } else if (!moved && elapsed >= holdMs) locked = true
        slide?.move(dx, dy, time)
    }

    fun up(
        key: KeyRef, dx: Float, dy: Float, time: Long, density: Float, slop: Int,
        bindings: Set<KeyGesture> = emptySet(), liveSlop: Int = slop
    ): KeyGesture? {
        // Lifting often hooks back toward the key. Use the farthest actual sample,
        // never combine the X and Y extremes of two different points.
        val rebound = peakX * peakX + peakY * peakY > dx * dx + dy * dy
        val x = if (rebound) peakX else dx
        val y = if (rebound) peakY else dy
        val direction = stroke(key, x, y, density, slop, bindings)
        // A short preview flick may select an unassigned direction for editing.
        // Executing a saved action requires the same travel as its live control.
        val pending = direction != null && direction in bindings &&
            direction != Companion.direction(key, x, y, density, liveSlop, bindings)
        return when {
            direction != null && HandleMode.isHandle(key) -> direction.takeUnless { pending }
            locked -> KeyGesture.HOLD
            pending -> null
            direction == KeyGesture.LEFT && slide?.settled(time) == true -> KeyGesture.STAY
            direction != null -> direction
            else -> {
                lastUp = time
                KeyGesture.taps(++count).also { pendingTap = KeySlot(key, it) }
            }
        }
    }

    private fun stroke(key: KeyRef, dx: Float, dy: Float, density: Float, slop: Int,
                       bindings: Set<KeyGesture>): KeyGesture? {
        if (dx * dx + dy * dy <= slop * slop) return null
        val x = abs(dx)
        val y = abs(dy)
        // A clear diagonal must remain configurable even if the key has an existing
        // up or sideways binding. Near an axis keep the live keyboard's preference.
        val diagonal = KeyGesturePolicy.diagonalLane(dx, dy, directions)
        if (diagonal != null && minOf(x, y) * 3 >= maxOf(x, y) * 2) return diagonal
        if (bindings.isNotEmpty()) {
            direction(key, dx, dy, density, slop, bindings)?.takeIf { it in bindings }?.let { return it }
        }
        return diagonal ?: when {
            x > y -> if (dx < 0) KeyGesture.LEFT else KeyGesture.RIGHT
            dy < 0 -> KeyGesture.UP
            else -> KeyGesture.DOWN
        }
    }
}

/** Selecting an unassigned gesture is reversible. Running a binding waits for its final count. */
internal enum class PreviewTap {
    SELECT, SWITCH, WAIT;

    companion object {
        fun route(
            slot: KeySlot, assigned: Set<KeyGesture>, editingGlobe: Boolean, hasText: Boolean,
            binding: KeyBinding? = null
        ): PreviewTap {
            val id = slot.key.id
            if (binding is KeyBinding.Tool && PreviewTool.resolve(binding.id) == PreviewTool.CONFIGURE)
                return SELECT
            if (slot.gesture in assigned) return WAIT
            if (slot.gesture == KeyGesture.TAP) {
                if (id == "world") return when {
                    assigned.any { it.tapCount > 1 } -> WAIT
                    editingGlobe -> SELECT
                    else -> SWITCH
                }
                if (id == "back" && hasText) return WAIT
                if (id in navigation || (id == "n1" && slot.key.layout == "pinyin_9")) return WAIT
            }
            if (slot.gesture == KeyGesture.DOUBLE && (id == "caps" || id == "t-penguin")) return WAIT
            return SELECT
        }

        private val navigation = setOf("numbers", "abc", "symbols", "caps", "dots", "expand",
            "t-penguin", "t-layout", "t-ink-mode")
    }
}
internal class KeyTrial(
    private val onStart: () -> Unit,
    private val onCount: (KeySlot?) -> Unit,
    private val onTap: (KeySlot, Set<KeyGesture>) -> PreviewTap,
    private val onFinish: (KeySlot) -> Unit
) {
    private val gesture = KeyPreviewGesture(KeyGesturePolicy.LONG_PRESS_MS)
    private var active: View? = null
    private var pending: View? = null
    private val deliverTap = Runnable {
        val button = pending
        val item = gesture.takeTap()
        cancel()
        if (item != null && button != null && button.isAttachedToWindow && button.isShown &&
            button.hasWindowFocus()) onFinish(item)
    }

    private fun clearTimer() {
        pending?.removeCallbacks(deliverTap)
        pending = null
    }

    fun cancel() {
        active?.parent?.requestDisallowInterceptTouchEvent(false)
        active?.isPressed = false
        active = null
        gesture.reset()
        clearTimer()
        onCount(null)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attach(view: View, key: KeyRef, bindings: () -> Set<KeyGesture>) {
        val density = view.resources.displayMetrics.density
        // A device's full-size scrolling threshold can span most of a preview key.
        val liveSlop = ViewConfiguration.get(view.context).scaledTouchSlop
        val slop = minOf(liveSlop, (density * 7).roundToInt())
        var first = -1
        var x = 0f
        var y = 0f
        view.setOnTouchListener { button, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // A second target may receive a split ACTION_DOWN from its parent.
                    if (active != null) {
                        cancel()
                        return@setOnTouchListener true
                    }
                    clearTimer()
                    gesture.finishBeforeDown(key, event.eventTime)?.let { previous ->
                        onCount(null)
                        onFinish(previous)
                        // A mode switch may have removed the old surface under the new finger.
                        if (!button.isAttachedToWindow || !button.isShown || !button.hasWindowFocus())
                            return@setOnTouchListener true
                    }
                    onStart()
                    active = button
                    button.parent?.requestDisallowInterceptTouchEvent(true)
                    button.drawableHotspotChanged(event.x, event.y)
                    button.isPressed = true
                    first = event.getPointerId(0)
                    x = event.x
                    y = event.y
                    gesture.down(key, event.eventTime, density)
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN ->
                    if (active === button || pending === button) cancel()
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (active === button) {
                    val index = event.findPointerIndex(first)
                    if (index < 0 || event.pointerCount != 1 || !button.isShown || !button.hasWindowFocus()) {
                        cancel()
                        return@setOnTouchListener true
                    }
                    for (sample in 0 until event.historySize) {
                        val time = event.getHistoricalEventTime(sample)
                        gesture.move(event.getHistoricalX(index, sample) - x, event.getHistoricalY(index, sample) - y,
                            time - event.downTime, time, slop)
                    }
                    val dx = event.getX(index) - x
                    val dy = event.getY(index) - y
                    gesture.move(dx, dy, event.eventTime - event.downTime, event.eventTime, slop)
                    if (event.actionMasked != MotionEvent.ACTION_MOVE) {
                        button.parent?.requestDisallowInterceptTouchEvent(false)
                        active = null
                        button.isPressed = false
                        val assigned = bindings()
                        val action = gesture.up(key, dx, dy, event.eventTime, density, slop, assigned, liveSlop)
                        if (action != null && action.tapCount > 0) {
                            val item = KeySlot(key, action)
                            if (onTap(item, assigned) == PreviewTap.SWITCH) {
                                cancel()
                                onFinish(item)
                            } else {
                                pending = button
                                onCount(item.takeIf { action.tapCount > 1 })
                                button.postDelayed(deliverTap, (event.eventTime + TapSequence.INTERVAL_MS -
                                    android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
                            }
                        } else if (action != null) {
                            onCount(null)
                            onFinish(KeySlot(key, action))
                        } else cancel()
                    }
                }
            }
            true
        }
    }
}
