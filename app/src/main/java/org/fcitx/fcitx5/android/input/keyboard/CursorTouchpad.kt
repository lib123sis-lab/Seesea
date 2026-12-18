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

private fun isCursorDragKey(view: View): Boolean = view is KeyView && view.id == R.id.button_space

/**
 * Touchpad cursor movement:
 * - horizontal drag on the space key moves the caret one char per [stepPx] (slower drags take
 *   larger steps so a long swipe can skip by word-ish units);
 * - horizontal drag on empty keyboard padding moves the caret freely with the same step size.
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
    private val stepPx: Float,
    private val slopPx: Float,
    private val blankTopInsetPx: Float,
    private val excludedView: View? = null,
    private val nativeComposition: () -> String? = { null },
) {

    companion object {
        /** Pure distance→character-count rule, shared with the unit test. */
        fun charsFor(dxPx: Float, stepPx: Float, slow: Boolean): Int {
            val step = if (slow) stepPx * 2.5f else stepPx
            return (dxPx / step).toInt()
        }
    }

    private enum class Mode { NONE, SPACE, BLANK }

    private val rootOffset = IntArray(2)
    private var mode = Mode.NONE
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var lastChars = 0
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
                // getGlobalVisibleRect is in root-view coordinates; rawX/Y are screen coordinates.
                host.rootView.getLocationOnScreen(rootOffset)
                mode = classify(event.rawX - rootOffset[0], event.rawY - rootOffset[1])
                downX = event.rawX
                downY = event.rawY
                downAt = event.eventTime
                lastChars = 0
                dragging = false
                gestureSession = service.inputSessionId
                gestureEdit = service.directEditGeneration
                gesturePreedit = PreeditLifecycle.currentGeneration
                gestureConnection = service.currentInputConnection
                gestureNativeText = nativeComposition()
                // Never consume the down event: a tap that hits no key must fall through to the
                // normal keyboard dispatch instead of disappearing into the touchpad.
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if ((mode == Mode.SPACE || mode == Mode.BLANK) && !dragging && horizontalDrag(event)) {
                    dragging = true
                    host.parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    reset()
                    return true
                }
            }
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
                dragging = true
                val chars = charsMoved(event)
                if (chars != lastChars) {
                    move(chars - lastChars)
                    lastChars = chars
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.NONE) return false
                reset()
                return true
            }
        }
        return false
    }

    private fun horizontalDrag(event: MotionEvent): Boolean = CursorDragPolicy.intercept(
        mode == Mode.SPACE, event.rawX - downX, event.rawY - downY,
        host.resources.displayMetrics.density * CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP, slopPx
    )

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

    private fun charsMoved(event: MotionEvent): Int {
        // A slow, deliberate drag moves the caret more per pixel (word-ish jumps) than a quick flick.
        val slow = event.eventTime - downAt > 500L
        return charsFor(event.rawX - downX, stepPx, slow)
    }

    private fun reset() {
        mode = Mode.NONE
        dragging = false
        lastChars = 0
        gestureConnection = null
        gestureNativeText = null
    }

    private fun classify(x: Float, y: Float): Mode {
        if (excludedView?.let { inside(it, x, y) } == true) return Mode.NONE
        val space = findCursorDragKey(host, x, y)
        if (space != null) return Mode.SPACE
        val rect = android.graphics.Rect()
        if (!host.getGlobalVisibleRect(rect) || y < rect.top + blankTopInsetPx) return Mode.NONE
        if (x !in rect.left.toFloat()..rect.right.toFloat()) return Mode.NONE
        // Only the strip below the last key row is padding; anything the hit test resolves to a
        // key stays NONE so the key gets the touch.
        val key = findKeyAt(host, x, y)
        return if (key == null) Mode.BLANK else Mode.NONE
    }

    private fun findCursorDragKey(view: View, x: Float, y: Float): View? {
        if (isCursorDragKey(view) && inside(view, x, y)) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findCursorDragKey(view.getChildAt(i), x, y)?.let { return it }
            }
        }
        return null
    }

    private fun findKeyAt(view: View, x: Float, y: Float): KeyView? {
        if (view is KeyView && inside(view, x, y)) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findKeyAt(view.getChildAt(i), x, y)?.let { return it }
            }
        }
        return null
    }

    private fun inside(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val rect = android.graphics.Rect()
        if (!view.getGlobalVisibleRect(rect)) return false
        return x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom
    }
}
