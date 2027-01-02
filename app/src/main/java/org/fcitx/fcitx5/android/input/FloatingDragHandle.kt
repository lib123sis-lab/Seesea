// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.MotionEvent
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement

internal class FloatingDragHandle(
    private val service: FcitxInputMethodService,
    private val keyboard: () -> View,
    private val enabled: () -> Boolean,
    private val position: () -> FloatingKeyboardPlacement.Position,
    private val bounds: () -> FloatingKeyboardPlacement.Bounds,
    private val move: (FloatingKeyboardPlacement.Position) -> Unit,
    private val saveFloatingProfile: () -> Unit,
) {
    var active = false
        private set

    fun create(context: android.content.Context, theme: Theme) =
        org.fcitx.fcitx5.android.input.bar.ui.ToolButton(context,R.drawable.ic_baseline_drag_handle_24,theme).apply {
            contentDescription = context.getString(R.string.i18n_input_floating_drag_desc)
            var startX=0f;var startY=0f;var left=0f;var top=0f;var moved=false
            var originalPosition=position()
            var lastTap=0L
            setOnClickListener {
                val now=android.os.SystemClock.uptimeMillis()
                if(lastTap>0 && now-lastTap<android.view.ViewConfiguration.getDoubleTapTimeout()) {
                    lastTap=0L
                    service.requestHideSelf(0)
                    return@setOnClickListener
                }
                lastTap=now
            }
            setOnLongClickListener {
                lastTap = 0L
                service.restoreFullKeyboard()
                true
            }
            val longPress = Runnable {
                if (isPressed && !moved && enabled()) {
                    isPressed = false
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    performLongClick()
                }
            }
            setOnTouchListener { v,event ->
                if(!enabled()) return@setOnTouchListener false
                if (!active && event.actionMasked != MotionEvent.ACTION_DOWN) return@setOnTouchListener true
                when(event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        active=true
                        startX=event.rawX;startY=event.rawY;left=keyboard().x;top=keyboard().y;moved=false
                        originalPosition=position()
                        v.parent.requestDisallowInterceptTouchEvent(true);v.isPressed=true
                        v.postDelayed(longPress, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx=event.rawX-startX;val dy=event.rawY-startY
                        if(event.pointerCount==1 && (moved || kotlin.math.abs(dx)+kotlin.math.abs(dy)>android.view.ViewConfiguration.get(context).scaledTouchSlop)) {
                            if(!moved) {
                                lastTap=0L
                                v.removeCallbacks(longPress)
                                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                            }
                            moved=true;move(bounds().position(left+dx,top+dy))
                        }
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        active=false
                        val clicked = v.isPressed
                        v.removeCallbacks(longPress)
                        v.isPressed=false;v.parent.requestDisallowInterceptTouchEvent(false)
                        if(moved) {
                            saveFloatingProfile()
                            // Translation alone need not schedule a new IME touch-region pass.
                            v.requestLayout()
                        }
                        else if (clicked) v.performClick()
                    }
                    android.view.MotionEvent.ACTION_CANCEL, android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                        active=false
                        v.removeCallbacks(longPress)
                        v.isPressed=false;v.parent.requestDisallowInterceptTouchEvent(false)
                        if (moved) {
                            move(originalPosition)
                            v.requestLayout()
                        }
                        moved=false
                    }
                }
                true
            }
        }
}
