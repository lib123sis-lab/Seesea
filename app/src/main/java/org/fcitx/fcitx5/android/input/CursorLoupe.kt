// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.MotionEvent
import android.view.View
import org.fcitx.fcitx5.android.input.keyboard.CursorTouchpad
import org.fcitx.fcitx5.android.input.magnifier.CursorMagnifier
import org.fcitx.fcitx5.android.input.magnifier.CursorMagnifierPolicy
import org.fcitx.fcitx5.android.input.magnifier.CursorMagnifierView
import org.fcitx.fcitx5.android.input.magnifier.MagnifierGesture
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import splitties.views.dsl.core.view

internal class CursorLoupe(
    private val root: View,
    private val preedit: PreeditComponent,
    private val cursorTouchpad: () -> CursorTouchpad,
    val diameter: Int,
    slop: Float,
) {
    val view = CursorMagnifierView(root.context, diameter)
    private val magnifierGesture = MagnifierGesture(slop)

    fun dismiss() {
        magnifierGesture.up()
        view.hide()
    }

    fun refreshIfVisible() {
        if (magnifierGesture.showing) refreshCursorMagnifier()
    }

    fun drive(event: MotionEvent, resizing: Boolean) {
        val gesture = magnifierGesture
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture.down(event.x, event.y, event.eventTime)
                // A new press can begin without the previous gesture reporting UP (window swap,
                // pointer cancellation); never leave the previous loupe on screen.
                if (!gesture.showing) view.hide()
            }

            MotionEvent.ACTION_MOVE -> if (!resizing && cursorTouchpad().isDragging && gesture.move(event.x, event.y, event.eventTime)) {
                refreshCursorMagnifier()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                if (gesture.up()) view.hide()
        }
    }

    private fun refreshCursorMagnifier() {
        if (!magnifierGesture.canRefresh(cursorTouchpad().isDragging, cursorTouchpad().isCurrentGesture)) {
            view.hide()
            return
        }
        view.render(
            CursorMagnifierPolicy.resolve(
                CursorMagnifierPolicy.Snapshot(
                    composingText = preedit.composingTextForMagnifier,
                    caretIndex = preedit.composingCaretForMagnifier,
                    anchor = cursorMagnifierAnchor(),
                    loupeDiameterPx = diameter,
                    keyboardTop = 0,
                    keyboardHeight = root.height,
                ),
                show = true,
            )
        )
    }

    /**
     * G38: the composing strip in this view's coordinates, or a degenerate rect when the strip is
     * not laid out. The strip's full width is the caret ruler, matching what the user sees.
     */
    private fun cursorMagnifierAnchor(): CursorMagnifier.Rect {
        val strip = preedit.ui.root
        val width = strip.measuredWidth
        val height = strip.measuredHeight
        if (width <= 0 || height <= 0) return CursorMagnifier.Rect(0, 0, 0, 0)
        return CursorMagnifier.Rect(
            strip.left,
            strip.top,
            strip.left + width,
            strip.top + height,
        )
    }
}
