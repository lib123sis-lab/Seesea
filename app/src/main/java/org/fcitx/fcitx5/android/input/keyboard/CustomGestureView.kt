/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.theme.GlassTouchLight
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.OnGestureListener

open class CustomGestureView(ctx: Context) : FrameLayout(ctx) {
    // Scale artwork only. Hit testing and measured candidate widths must stay unchanged.
    internal var pressTarget: View? = null

    override fun setPressed(pressed: Boolean) {
        val changed = isPressed != pressed
        super.setPressed(pressed)
        if (changed) pressTarget?.let { org.fcitx.fcitx5.android.design.KeyMotion.press(it, pressed) }
    }


    enum class SwipeAxis { X, Y }

    enum class GestureType { Down, Move, Up, Cancel }

    data class Event(
        val type: GestureType,
        val consumed: Boolean,
        val x: Float,
        val y: Float,
        val countX: Int,
        val countY: Int,
        val totalX: Int,
        val totalY: Int
    )

    fun interface OnGestureListener {
        fun onGesture(view: View, event: Event): Boolean

        companion object {
            val Empty = OnGestureListener { _, _ -> false }
        }
    }

    private val lifecycleScope by lazy {
        findViewTreeLifecycleOwner()?.lifecycleScope!!
    }

    @Volatile
    private var touchMovedOutside = false

    @Volatile
    var longPressTriggered = false
        private set
    var longPressEnabled = false
    private var longPressJob: Job? = null

    @Volatile
    var longPressFeedbackEnabled = true

    @Volatile
    private var repeatStarted = false
    var repeatEnabled = false
    private var repeatJob: Job? = null

    var swipeEnabled = false
    var swipeRepeatEnabled = false
    var swipeThresholdX = 24f
    var swipeThresholdY = 24f

    private var swipeRepeatTriggered = false
    private var swipeLastX = -1f
    private var swipeLastY = -1f
    private var swipeXUnconsumed = 0f
    private var swipeYUnconsumed = 0f
    private var swipeTotalX = 0
    private var swipeTotalY = 0
    private var gestureConsumed = false
    private var gestureActive = false
    private val glassTouchLight = GlassTouchLight(this)

    var doubleTapEnabled = false

    /** 为 true 时第一次点击要等双击窗口过去才生效（自定义双击键用，见 [KeyDef.Behavior.DoubleTap]）。 */
    var deferClickForDoubleTap = false

    private var pendingSingleClick: Runnable? = null
    private var lastClickTime = 0L
    private var maybeDoubleTap = false

    var onDoubleTapListener: ((View) -> Unit)? = null
    var onRepeatListener: ((View, Long) -> Unit)? = null

    /**
     * G35：可选的重复间隔曲线，参数是本次按压已持续的毫秒数。
     * 为 null 时保持旧的固定 [NineKeyBackspaceTiming.INTERVAL_MS] 节拍（其他 Repeat 键不受影响）。
     */
    var repeatIntervalProvider: ((Long) -> Long)? = null
    internal var onPlainTap: ((Float, Float) -> Unit)? = null
    var onGestureListener: OnGestureListener? = null
    var leftSwipeHoldEnabled = false
    var onLeftSwipeHoldListener: ((View) -> Unit)? = null
    private var leftSwipeHoldJob: Job? = null
    private var leftSwipeHoldTriggered = false
    private val slideHold = SlideHoldGate(resources.displayMetrics.density)
    private var clearConnection: android.view.inputmethod.InputConnection? = null
    private var clearSession = -1L
    private var clearFired = false
    private var clearStart = -1
    private var clearEnd = -1

    /**
     * M-22: editor identity captured on [MotionEvent.ACTION_DOWN]. A long press that outlives
     * its input connection (host switch, editor swap, IME teardown) must not surface a panel or
     * commit anything into the next editor.
     */
    private var pressConnection: android.view.inputmethod.InputConnection? = null
    private var pressSession = -1L
    private fun imeService(): FcitxInputMethodService? {
        var ctx: Context? = context
        repeat(12) {
            if (ctx is FcitxInputMethodService) return ctx as FcitxInputMethodService
            ctx = (ctx as? ContextWrapper)?.baseContext ?: return null
        }
        return null
    }
    private fun trackClear(event: MotionEvent): Boolean {
        if (leftSwipeHoldEnabled && clearFired) return true
        if (!leftSwipeHoldEnabled || !slideHold.move(event.rawX, event.rawY, SystemClock.uptimeMillis())) return false
        if (!leftSwipeHoldTriggered) {
            leftSwipeHoldTriggered = true; gestureConsumed = true
            imeService()?.takeIf { it.currentInputConnection === clearConnection && it.inputSessionId == clearSession && clearStart >= 0 && clearEnd >= 0 }
                ?.currentInputConnection?.setSelection(clearStart, clearEnd)
        }
        longPressJob?.cancel(); longPressJob = null
        repeatJob?.cancel(); repeatJob = null
        leftSwipeHoldJob?.cancel()
        leftSwipeHoldJob = lifecycleScope.launch {
            delay(slideHold.remaining(SystemClock.uptimeMillis()))
            val ime = imeService()
            if (isAttachedToWindow && isShown && isEnabled && slideHold.settled(SystemClock.uptimeMillis()) &&
                ime != null && ime.currentInputConnection === clearConnection && ime.inputSessionId == clearSession) {
                InputFeedbacks.hapticFeedback(this@CustomGestureView, true)
                clearFired = true
                onLeftSwipeHoldListener?.invoke(this@CustomGestureView)
                slideHold.reset()
            }
        }
        return true
    }

    var soundEffect: InputFeedbacks.SoundEffect = InputFeedbacks.SoundEffect.Standard

    protected open fun emitKeyHaptic(longPress: Boolean = false, keyUp: Boolean = false) {
        InputFeedbacks.hapticFeedback(this, longPress, keyUp)
    }

    protected open fun emitKeySound() {
        InputFeedbacks.soundEffect(soundEffect)
    }

    private val touchSlop: Float = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()

    init {
        // disable system sound effect and haptic feedback
        isSoundEffectsEnabled = false
        isHapticFeedbackEnabled = false
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (!enabled) {
            isPressed = false
        }
    }

    private fun pointInView(x: Float, y: Float): Boolean {
        return -touchSlop <= x &&
                -touchSlop <= y &&
                x < (width + touchSlop) &&
                y < (height + touchSlop)
    }

    /**
     * M-22: the editor that received ACTION_DOWN must still own the input connection. When the
     * user switches fields/apps mid-press, the old space gesture must not commit into (or pop the
     * keyboard picker over) the new editor.
     */
    private fun pressStillCurrent(): Boolean {
        val expected = pressConnection ?: return true
        val ime = imeService() ?: return false
        return ime.currentInputConnection === expected && ime.inputSessionId == pressSession
    }

    private var pendingSpaceVoice: Runnable? = null

    internal fun cancelSpaceVoice() {
        pendingSpaceVoice?.let { removeCallbacks(it) }
        pendingSpaceVoice = null
    }

    internal fun armSpaceVoice(open: () -> Unit) {
        if (pendingSpaceVoice != null || gestureConsumed || longPressTriggered) return
        longPressJob?.cancel()
        val request = Runnable {
            pendingSpaceVoice = null
            if (gestureActive && !gestureConsumed && !longPressTriggered && isEnabled &&
                isAttachedToWindow && isShown && pressStillCurrent()) {
                gestureConsumed = true
                isPressed = false
                open()
            }
        }
        pendingSpaceVoice = request
        postDelayed(request, CursorDragPolicy.VOICE_HOLD_MS)
    }

    private fun resetState() {
        cancelSpaceVoice()
        touchMovedOutside = false
        slideHold.reset()
        clearFired = false
        clearConnection = null
        pressConnection = null
        pressSession = -1L
        leftSwipeHoldJob?.cancel()
        leftSwipeHoldJob = null
        leftSwipeHoldTriggered = false
        longPressTriggered = false
        if (longPressEnabled) {
            longPressTriggered = false
            longPressJob?.cancel()
            longPressJob = null
        }
        if (repeatEnabled) {
            repeatStarted = false
            repeatJob?.cancel()
            repeatJob = null
        }
        if (swipeEnabled) {
            if (swipeRepeatEnabled) {
                swipeRepeatTriggered = false
            }
            swipeXUnconsumed = 0f
            swipeYUnconsumed = 0f
            swipeTotalX = 0
            swipeTotalY = 0
            gestureConsumed = false
        }
        // double tap state should be preserved on touch up
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) return false
                gestureActive = true
                if (org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive) {
                    glassTouchLight.press(x, y)
                }
                slideHold.down(event.rawX, event.rawY, SystemClock.uptimeMillis())
                val imeAtDown = imeService()
                if (imeAtDown != null) {
                    clearConnection = imeAtDown.currentInputConnection
                    clearSession = imeAtDown.inputSessionId
                    clearStart = imeAtDown.currentInputSelection.start
                    clearEnd = imeAtDown.currentInputSelection.end
                    pressConnection = imeAtDown.currentInputConnection
                    pressSession = imeAtDown.inputSessionId
                } else {
                    clearConnection = null
                    clearSession = -1L
                    pressConnection = null
                    pressSession = -1L
                }
                drawableHotspotChanged(x, y)
                isPressed = true
                emitKeyHaptic()
                emitKeySound()
                dispatchGestureEvent(GestureType.Down, x, y)
                if (longPressEnabled) {
                    longPressJob?.cancel()
                    longPressJob = lifecycleScope.launch {
                        delay(longPressDelay.toLong())
                        // M-22: the finger may still be down while the editor/host changed.
                        // A stale hold must not pop the space picker over the next editor.
                        if (!gestureActive || !isAttachedToWindow || !isShown) return@launch
                        if (!pressStillCurrent()) return@launch
                        if (longPressFeedbackEnabled) {
                            emitKeyHaptic(longPress = true)
                        }
                        longPressTriggered = performLongClick()
                    }
                }
                if (repeatEnabled) {
                    repeatJob?.cancel()
                    // G35: measure the hold from the ACTION_DOWN itself so the curve also sees the
                    // 400 ms lead-in before the first repeat.
                    val downAt = SystemClock.uptimeMillis()
                    repeatJob = lifecycleScope.launch {
                        // T7: first repeat after 400 ms. G35 keys then follow their own interval
                        // curve; other Repeat keys keep the fixed 60 ms cadence.
                        delay(NineKeyBackspaceTiming.INITIAL_DELAY_MS)
                        repeatStarted = true
                        while (isActive && isEnabled) {
                            val triggerAt = SystemClock.uptimeMillis()
                            val heldMs = triggerAt - downAt
                            onRepeatListener?.invoke(this@CustomGestureView, heldMs)
                            val interval = (repeatIntervalProvider?.invoke(heldMs)
                                ?: NineKeyBackspaceTiming.INTERVAL_MS).coerceAtLeast(1L)
                            val t = interval - (SystemClock.uptimeMillis() - triggerAt)
                            if (t > 0) delay(t)
                        }
                    }
                }
                if (swipeEnabled) {
                    swipeLastX = x
                    swipeLastY = y
                }
            }
            MotionEvent.ACTION_UP -> {
                gestureActive = false
                glassTouchLight.release()
                isPressed = false
                emitKeyHaptic(keyUp = true)
                val pressCurrent = pressStillCurrent()
                if (!leftSwipeHoldTriggered && pressCurrent) dispatchGestureEvent(GestureType.Up, event.x, event.y)
                val shouldPerformClick = pressCurrent && !(touchMovedOutside ||
                        longPressTriggered ||
                        repeatStarted ||
                        swipeRepeatTriggered ||
                        gestureConsumed)
                resetState()
                if (shouldPerformClick) {
                    if (!doubleTapEnabled) onPlainTap?.invoke(x, y)
                    if (doubleTapEnabled) {
                        val now = System.currentTimeMillis()
                        if (maybeDoubleTap && now - lastClickTime <= longPressDelay) {
                            maybeDoubleTap = false
                            pendingSingleClick?.let { removeCallbacks(it) }
                            pendingSingleClick = null
                            onDoubleTapListener?.invoke(this)
                        } else if (deferClickForDoubleTap) {
                            maybeDoubleTap = true
                            val runnable = Runnable {
                                pendingSingleClick = null
                                maybeDoubleTap = false
                                performClick()
                            }
                            pendingSingleClick = runnable
                            postDelayed(runnable, longPressDelay.toLong())
                        } else {
                            maybeDoubleTap = true
                            performClick()
                        }
                        lastClickTime = now
                    } else {
                        performClick()
                    }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isEnabled) return false
                // M-22: a mid-press editor/host switch ends the old gesture immediately.
                if (!pressStillCurrent()) {
                    cancelSpaceVoice()
                    longPressJob?.cancel()
                    longPressJob = null
                    repeatJob?.cancel()
                    repeatJob = null
                    leftSwipeHoldJob?.cancel()
                    leftSwipeHoldJob = null
                    isPressed = false
                    touchMovedOutside = true
                    return true
                }
                if (trackClear(event)) return true
                drawableHotspotChanged(x, y)
                if (!touchMovedOutside && !pointInView(x, y)) {
                    touchMovedOutside = true
                    if (longPressEnabled) {
                        longPressJob?.cancel()
                        longPressJob = null
                    }
                    if (repeatEnabled) {
                        repeatJob?.cancel()
                        repeatJob = null
                    }
                    if (repeatStarted || !swipeEnabled) {
                        isPressed = false
                    }
                }
                if (!swipeEnabled || longPressTriggered || repeatStarted || leftSwipeHoldTriggered) return true
                val countX = consumeSwipe(x, SwipeAxis.X)
                val countY = consumeSwipe(y, SwipeAxis.Y)
                dispatchGestureEvent(GestureType.Move, x, y, countX, countY)
                swipeLastX = x
                swipeLastY = y

                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                gestureActive = false
                glassTouchLight.release()
                isPressed = false
                dispatchGestureEvent(GestureType.Cancel, event.x, event.y)
                resetState()
                // reset double tap state on cancel
                if (doubleTapEnabled) {
                    maybeDoubleTap = false
                    lastClickTime = 0
                    pendingSingleClick?.let { removeCallbacks(it) }
                    pendingSingleClick = null
                }
                return true
            }
        }
        return true
    }

    override fun onDrawForeground(canvas: android.graphics.Canvas) {
        super.onDrawForeground(canvas)
        glassTouchLight.draw(canvas)
    }

    private fun dispatchGestureEvent(
        type: GestureType,
        x: Float,
        y: Float,
        countX: Int = 0,
        countY: Int = 0
    ) {
        val event = Event(type, gestureConsumed, x, y, countX, countY, swipeTotalX, swipeTotalY)
        val consumed = onGestureListener?.onGesture(this, event) ?: return
        if (consumed && !gestureConsumed) {
            gestureConsumed = true
        }
    }

    private fun consumeSwipe(current: Float, axis: SwipeAxis): Int {
        val unconsumed: Float
        val threshold: Float
        when (axis) {
            SwipeAxis.X -> {
                unconsumed = current - swipeLastX + swipeXUnconsumed
                threshold = swipeThresholdX
            }
            SwipeAxis.Y -> {
                unconsumed = current - swipeLastY + swipeYUnconsumed
                threshold = swipeThresholdY
            }
        }
        val remains: Float = unconsumed % threshold
        val count: Int = (unconsumed / threshold).toInt()
        if (count != 0) {
            if (swipeRepeatEnabled && !swipeRepeatTriggered) {
                swipeRepeatTriggered = true
            }
            if (longPressEnabled && !longPressTriggered) {
                longPressJob?.cancel()
                longPressJob = null
            }
            if (repeatEnabled && !repeatStarted) {
                repeatJob?.cancel()
                repeatJob = null
            }
        }
        when (axis) {
            SwipeAxis.X -> {
                swipeXUnconsumed = remains
                swipeTotalX += count
            }
            SwipeAxis.Y -> {
                swipeYUnconsumed = remains
                swipeTotalY += count
            }
        }
        return count
    }

    override fun setOnLongClickListener(l: OnLongClickListener?) {
        longPressEnabled = l != null
        super.setOnLongClickListener(l)
    }

    override fun onDetachedFromWindow() {
        glassTouchLight.stop()
        if (gestureActive) {
            gestureActive = false
            dispatchGestureEvent(GestureType.Cancel, swipeLastX, swipeLastY)
        }
        resetState()
        super.onDetachedFromWindow()
    }

    companion object {
        val longPressDelay by AppPrefs.getInstance().keyboard.longPressDelay
        const val RepeatInterval = 50L
    }
}
