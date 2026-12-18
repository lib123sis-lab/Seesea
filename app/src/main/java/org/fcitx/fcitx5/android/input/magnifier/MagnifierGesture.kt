/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.magnifier

import kotlin.math.abs

/**
 * G38: decide *when* the in-keyboard cursor magnifier is on screen.
 *
 * The magnifier rides the caret drag the keyboard already owns (`CursorTouchpad`): a long press on
 * space or on blank keyboard padding followed by a horizontal drag. This class is the whole timing
 * rule, kept free of `MotionEvent` so the JVM test can drive it with plain numbers:
 *
 * * [down] arms the gesture and never shows anything — a plain tap must stay a tap;
 * * [move] shows only once the touch has travelled horizontally past [slopPx] **and** the press has
 *   lasted [longPressMs]. A quick flick moves the caret but must not flash a loupe;
 * * once showing, every [move] keeps it on screen and follows the finger;
 * * [up] reports whether it was on screen, so the caller can hide it on both UP and CANCEL.
 *
 * Coordinates are whatever the caller feeds in (the IME passes keyboard-local pixels); only the
 * deltas matter here.
 */
class MagnifierGesture(
    private val slopPx: Float,
    private val longPressMs: Long = DEFAULT_LONG_PRESS_MS,
) {

    enum class Phase { IDLE, ARMED, SHOWING }

    var phase: Phase = Phase.IDLE
        private set

    private var downX = 0f
    private var downY = 0f
    private var downAtMs = 0L

    /** Latest finger x, keyboard-local, so the caller can re-place the loupe on every move. */
    var pointerX = 0f
        private set

    /** Latest finger y, keyboard-local. */
    var pointerY = 0f
        private set

    /** The magnifier should be painted right now. */
    val showing: Boolean get() = phase == Phase.SHOWING

    fun canRefresh(acceptedDrag: Boolean, ownerCurrent: Boolean): Boolean =
        showing && acceptedDrag && ownerCurrent

    fun down(x: Float, y: Float, atMs: Long) {
        downX = x
        downY = y
        downAtMs = atMs
        pointerX = x
        pointerY = y
        phase = Phase.ARMED
    }

    /**
     * @return true when the magnifier should be visible after this move: freshly started (the
     *   caller should re-read the composing text) or already showing (the caller should only move
     *   it).
     */
    fun move(x: Float, y: Float, atMs: Long): Boolean {
        if (phase == Phase.IDLE) return false
        pointerX = x
        pointerY = y
        if (phase == Phase.SHOWING) return true
        val dx = x - downX
        val dy = y - downY
        val horizontal = abs(dx) > slopPx && abs(dx) > abs(dy)
        val longEnough = atMs - downAtMs >= longPressMs
        if (!horizontal || !longEnough) return false
        phase = Phase.SHOWING
        return true
    }

    /** @return true when the magnifier was visible and has just been hidden. */
    fun up(): Boolean {
        val wasShowing = phase == Phase.SHOWING
        phase = Phase.IDLE
        return wasShowing
    }

    companion object {
        /**
         * Shorter than the platform's 500ms long-press: the loupe must appear while the user is
         * still dragging, and `CursorTouchpad` already makes slow drags move by words.
         */
        const val DEFAULT_LONG_PRESS_MS = 350L
    }
}
