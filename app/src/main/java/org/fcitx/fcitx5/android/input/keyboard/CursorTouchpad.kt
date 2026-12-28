/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.view.MotionEvent
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle

private fun isSpaceKey(view: View): Boolean = view is KeyView &&
    (view.id == R.id.button_space || view.id == R.id.button_space_right)

/**
 * Touchpad cursor movement:
 * - horizontal drag on the space key moves the caret one character per 10 dp;
 * - pressing blank padding for half a second before dragging enables a finer pace.
 *
 * The gesture stays out of the way until the touch actually moves horizontally past [slopPx],
 * so tapping space still commits a space and pressing keys is unaffected.
 *
 * Empty padding is *not* consumed on `ACTION_DOWN` any more: the old code swallowed every down
 * event whose hit test missed a [KeyView], which made the whole bottom row dead whenever the
 * geometry drifted (bottom padding, navigation-bar inset, floating drag handle). Now padding only
 * takes over once a real horizontal drag starts, so a tap can never be lost here.
 */
internal class CursorTouchpad(
    private val host: View,
    private val service: FcitxInputMethodService,
    private val slopPx: Float,
    private val blankTopInsetPx: Float,
    private val excludedView: View? = null,
    private val excludedLift: View? = null,
    private val nativeComposition: () -> String? = { null },
) {

    companion object {
        private fun step(stepPx: Float, slow: Boolean) = if (slow) stepPx * 2.5f else stepPx

        /** Pure distance→character-count rule, shared with the unit test. */
        fun charsFor(dxPx: Float, stepPx: Float, slow: Boolean): Int =
            (dxPx / step(stepPx, slow)).toInt()
    }

    internal class Steps(private val stepPx: Float) {
        private var anchor = 0f
        private var precision = false

        fun start(x: Float, precision: Boolean) {
            anchor = x
            this.precision = precision
        }

        fun consume(x: Float): Int {
            val delta = charsFor(x - anchor, stepPx, precision)
            anchor += delta * step(stepPx, precision)
            return delta
        }
    }

    private enum class Mode { NONE, SPACE, BLANK }

    private val rootOffset = IntArray(2)
    private val hitRect = android.graphics.Rect()
    private val stepPx = host.resources.displayMetrics.density * CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP
    private var mode = Mode.NONE
    private var spaceView: KeyView? = null
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private val steps = Steps(stepPx)
    private var dragging = false
    private var gestureSession = -1L
    private var gestureEdit = -1L
    private var gesturePreedit = -1L
    private var gestureConnection: android.view.inputmethod.InputConnection? = null
    private var gestureNativeText: String? = null
    val isDragging: Boolean get() = dragging
    val isCurrentGesture: Boolean get() = dragging && gestureConnection != null &&
        gestureConnection === service.currentInputConnection && gestureSession == service.inputSessionId &&
        gestureEdit == service.directEditGeneration && gesturePreedit == PreeditLifecycle.currentGeneration &&
        gestureNativeText == nativeComposition()

    /** Called from onInterceptTouchEvent. Returns true only once a horizontal drag starts. */
    fun onIntercept(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                // getGlobalVisibleRect is in root-view coordinates; rawX/Y are screen coordinates.
                host.rootView.getLocationOnScreen(rootOffset)
                mode = classify(event.rawX - rootOffset[0], event.rawY - rootOffset[1])
                if (mode == Mode.NONE) return false
                downX = event.rawX
                downY = event.rawY
                downAt = event.eventTime
                gestureSession = service.inputSessionId
                gestureEdit = service.directEditGeneration
                gesturePreedit = PreeditLifecycle.currentGeneration
                gestureConnection = service.currentInputConnection
                gestureNativeText = nativeComposition()
                // Never consume the down event: a tap that hits no key must fall through to the
                // normal keyboard dispatch instead of disappearing into the touchpad.
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> reset()
            MotionEvent.ACTION_MOVE -> {
                if (mode != Mode.NONE && !dragging && horizontalDrag(event)) {
                    // Android sends CANCEL to the child on this frame. The next frame may be UP.
                    track(event)
                    host.parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                // A fast flick need not contain a MOVE sample.
                val flick = mode == Mode.SPACE && event.eventTime - downAt < KeyGesturePolicy.LONG_PRESS_MS &&
                    horizontalDrag(event)
                if (flick) track(event)
                reset()
                return flick
            }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return false
    }

    /** Called from onTouchEvent after interception (or for the blank-padding case). */
    fun onTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Nothing to consume before a drag starts.
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.NONE) return false
                if (!dragging && !horizontalDrag(event)) return false
                track(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                if (mode == Mode.NONE) return false
                if (dragging && event.actionMasked == MotionEvent.ACTION_UP) track(event)
                reset()
                return true
            }
        }
        return false
    }

    private fun horizontalDrag(event: MotionEvent): Boolean {
        // A custom space gesture is resolved by the key. Do not send it CANCEL from the parent.
        if (spaceView?.bindings?.takesCursorDrag(event.rawX - downX, event.rawY - downY) == true ||
            spaceView?.holdReached == true) return false
        return CursorDragPolicy.intercept(
            mode == Mode.SPACE, event.rawX - downX, event.rawY - downY,
            stepPx, slopPx
        )
    }

    private fun move(delta: Int) {
        val owner = gestureSession
        val edit = gestureEdit
        val generation = gesturePreedit
        val connection = gestureConnection
        val text = gestureNativeText
        fun current() = connection != null && connection === service.currentInputConnection &&
            owner == service.inputSessionId && edit == service.directEditGeneration &&
            generation == PreeditLifecycle.currentGeneration
        when (CursorDragPolicy.route(text != null, current() && (text != null || nativeComposition() == null))) {
            CursorDragPolicy.Route.DROP -> return
            CursorDragPolicy.Route.HOST -> service.applySelectionOffset(delta, delta)
            CursorDragPolicy.Route.ENGINE -> service.postFcitxJob {
                if (!current() || inputPanelCached.preedit.toString() != text)
                    return@postFcitxJob
                val key = if (delta < 0) FcitxKeyMapping.FcitxKey_Left else FcitxKeyMapping.FcitxKey_Right
                repeat(kotlin.math.abs(delta)) {
                    if (!current() || inputPanelCached.preedit.toString() != text)
                        return@postFcitxJob
                    sendKey(KeySym(key), KeyStates.Virtual)
                }
            }
        }
    }

    private fun track(event: MotionEvent) {
        // Lock the pace once. Rescaling the entire distance after 500 ms moved the
        // cursor backwards even with a stationary finger. Carry sub-step movement forward.
        if (!dragging) {
            steps.start(downX, precision = mode == Mode.BLANK && event.eventTime - downAt > 500L)
            dragging = true
        }
        val delta = steps.consume(event.rawX)
        if (delta != 0) move(delta)
    }

    private fun reset() {
        mode = Mode.NONE
        spaceView = null
        dragging = false
        gestureConnection = null
        gestureNativeText = null
    }

    private fun classify(x: Float, y: Float): Mode {
        if (excludedView?.let { inside(it, x, y) } == true) return Mode.NONE
        if (excludedLift?.let { inside(it, x, y) } == true) return Mode.NONE
        if (!inside(host, x, y)) return Mode.NONE
        val belowStrip = y >= hitRect.top + blankTopInsetPx
        val view = findKeyAt(host, x, y)
        if (view != null && isSpaceKey(view)) {
            spaceView = view
            return Mode.SPACE
        }
        return if (belowStrip && view == null) Mode.BLANK else Mode.NONE
    }

    private fun findKeyAt(view: View, x: Float, y: Float): KeyView? {
        if (view is KeyView) return if (inside(view, x, y)) view else null
        if (view is android.view.ViewGroup && inside(view, x, y)) {
            for (i in 0 until view.childCount) {
                findKeyAt(view.getChildAt(i), x, y)?.let { return it }
            }
        }
        return null
    }

    private fun inside(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (!view.getGlobalVisibleRect(hitRect)) return false
        return x >= hitRect.left && x < hitRect.right && y >= hitRect.top && y < hitRect.bottom
    }
}
