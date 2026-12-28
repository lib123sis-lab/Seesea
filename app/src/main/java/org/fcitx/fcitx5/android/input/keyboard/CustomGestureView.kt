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
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.theme.GlassTouchLight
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
    private var pressStartedAt = 0L
    private var ownerPointer = MotionEvent.INVALID_POINTER_ID
    internal val gestureLocked: Boolean get() =
        holdReached || repeatStarted || swipeRepeatTriggered || gestureConsumed || bindings?.claimed != null
    private val glassTouchLight = GlassTouchLight(this)

    var doubleTapEnabled = false

    /** Only keys with a custom tap sequence wait for more taps. */
    var deferClickForDoubleTap = false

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
    internal var typingOrder: TypingPressOrder? = null
    internal var acceptRepeatedKey = false
    private var repeatedKey: TypingPressOrder.RepeatedKey? = null
    internal var bindings: KeyTouchBindings? = null
    internal var holdReached = false
        private set
    internal var orderedTap = false
    private var typingPress: TypingPressOrder.Press? = null
    var onGestureListener: OnGestureListener? = null
    var leftSwipeHoldEnabled = false
    var onLeftSwipeHoldListener: ((View) -> Unit)? = null
    private var leftSwipeHoldJob: Job? = null
    private val slideHold = SlideHoldGate(resources.displayMetrics.density)
    private var clearFired = false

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
    private fun trackClear(event: MotionEvent) {
        if (clearFired || !leftSwipeHoldEnabled ||
            !slideHold.move(event.rawX, event.rawY, SystemClock.uptimeMillis())) return
        longPressJob?.cancel(); longPressJob = null
        repeatJob?.cancel(); repeatJob = null
        leftSwipeHoldJob?.cancel()
        leftSwipeHoldJob = lifecycleScope.launch {
            delay(slideHold.remaining(SystemClock.uptimeMillis()))
            if (!gestureActive || !isAttachedToWindow || !isShown || !isEnabled ||
                !slideHold.settled(SystemClock.uptimeMillis()) || pressConnection == null ||
                !pressStillCurrent()) return@launch
            // Keep the selection alive for a quick left flick. Only a completed stay takes
            // ownership and restores the pre-drag selection before running the new action.
            if (bindings?.claimed == null) dispatchGestureEvent(GestureType.Cancel, swipeLastX, swipeLastY)
            clearFired = true
            gestureConsumed = true
            slideHold.reset()
            InputFeedbacks.hapticFeedback(this@CustomGestureView, true)
            onLeftSwipeHoldListener?.invoke(this@CustomGestureView)
        }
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
     * user switches fields/apps mid-press, the gesture must not affect the new editor.
     */
    private fun pressStillCurrent(
        expected: android.view.inputmethod.InputConnection? = pressConnection,
        session: Long = pressSession
    ): Boolean {
        if (expected == null) return session == -1L
        val ime = imeService() ?: return false
        return ime.currentInputConnection === expected && ime.inputSessionId == session
    }

    private var pendingSpaceVoice: Runnable? = null

    /** A reassigned rightward delete gesture only shortens an existing selection. */
    internal fun shrinkSelection() {
        val ime = imeService() ?: return
        val range = ime.currentInputSelection
        if (range.start >= 0 && range.start < range.end) ime.applySelectionOffset(1)
    }

    /** Queue custom actions behind older thumb presses using the same editor/session guard. */
    internal fun deliverBound(action: () -> Unit) {
        cancelRepeatedKey()
        val ordered = typingPress
        typingPress = null
        if (ordered == null) {
            if (isEnabled && isAttachedToWindow && isShown && pressStillCurrent()) action()
            return
        }
        val owner = pressConnection
        val session = pressSession
        ordered.finish {
            if (isEnabled && isAttachedToWindow && isShown && pressStillCurrent(owner, session)) action()
        }
    }

    /** Claim before the native key gets a MOVE, so a rebound drag cannot both move the
     * caret and run its shortcut. A HOLD popup, once open, keeps its entire selection path. */
    private fun handleBoundSwipe(event: MotionEvent, up: Boolean): Boolean {
        val binding = bindings ?: return false
        if (holdReached || repeatStarted) return false
        val gesture = binding.claimed ?: run {
            if (gestureConsumed) return false
            val claimed = binding.claim(event.x, event.y)
                ?: return !up && binding.pendingDiagonal(event.x, event.y)
            if (deferClickForDoubleTap) typingOrder?.beforeNonTap(this)
            longPressJob?.cancel()
            repeatJob?.cancel()
            cancelSpaceVoice()
            dispatchGestureEvent(GestureType.Cancel, event.x, event.y)
            if (claimed == KeyGesture.UP && (id == org.fcitx.fcitx5.android.R.id.button_space ||
                        id == org.fcitx.fcitx5.android.R.id.button_space_right ||
                        id == org.fcitx.fcitx5.android.R.id.button_mini_space) && !up) {
                armSpaceVoice { deliverBound { binding.dispatch(KeyGesture.UP) } }
            }
            claimed
        }
        // A separate left-slide-and-hold still wins over an ordinary left flick.
        if (!up && gesture == KeyGesture.LEFT && leftSwipeHoldEnabled) trackClear(event)
        if (up && !gestureConsumed) {
            deliverBound { binding.dispatch(gesture) }
        }
        return true
    }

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
        ownerPointer = MotionEvent.INVALID_POINTER_ID
        holdReached = false
        gestureConsumed = false
        touchMovedOutside = false
        slideHold.reset()
        clearFired = false
        pressConnection = null
        pressSession = -1L
        leftSwipeHoldJob?.cancel()
        leftSwipeHoldJob = null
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
        }
        // double tap state should be preserved on touch up
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // ViewGroup splits different keys for two-thumb typing, but pointers that hit
        // the same key can still share a MotionEvent. Only the original finger may
        // steer a held popup or complete a gesture. Never promote a secondary finger.
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (acceptRepeatedKey && !doubleTapEnabled && gestureActive && !gestureLocked &&
                    typingPress != null && isEnabled && pressStillCurrent()) {
                    val owner = pressConnection
                    val session = pressSession
                    val repeats = repeatedKey ?: typingOrder?.RepeatedKey { x, y ->
                        if (isEnabled && isAttachedToWindow && isShown && pressStillCurrent(owner, session)) {
                            onPlainTap?.invoke(x, y)
                            performClick()
                        }
                    }?.also { repeatedKey = it }
                    val index = event.actionIndex
                    repeats?.down(event.getPointerId(index), event.getX(index), event.getY(index), event.eventTime)
                    emitKeyHaptic()
                    emitKeySound()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val released = event.actionMasked != MotionEvent.ACTION_MOVE
                repeatedKey?.let { repeats ->
                    if (!released) {
                        for (i in 0 until event.pointerCount) {
                            repeats.move(event.getPointerId(i), event.getX(i), event.getY(i), touchSlop)
                        }
                    } else if (event.getPointerId(event.actionIndex) != ownerPointer) {
                        val i = event.actionIndex
                        val x = event.getX(i)
                        val y = event.getY(i)
                        repeats.up(event.getPointerId(i), x, y, event.eventTime, KeyGesturePolicy.LONG_PRESS_MS, pointInView(x, y))
                        if (!gestureActive && repeats.empty) repeatedKey = null
                        return true
                    }
                }
                if (!gestureActive) return true
                val index = event.findPointerIndex(ownerPointer)
                if (index < 0 || (released && event.actionIndex != index)) return true
                if (index != 0 || event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                    val primary = MotionEvent.obtain(event)
                    if (released) primary.action = MotionEvent.ACTION_UP
                    primary.setLocation(event.getX(index), event.getY(index))
                    try { return handleOwnerTouch(primary) } finally { primary.recycle() }
                }
            }
        }
        return handleOwnerTouch(event)
    }

    private fun cancelRepeatedKey() {
        val repeats = repeatedKey ?: return
        repeatedKey = null
        repeats.cancel()
    }

    private fun handleOwnerTouch(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) return false
                cancelRepeatedKey()
                ownerPointer = event.getPointerId(0)
                typingPress?.finish()
                typingOrder?.beforeDown(this)
                typingPress = if (deferClickForDoubleTap || (orderedTap && !doubleTapEnabled))
                    typingOrder?.begin() else null
                bindings?.down(x, y)
                pressStartedAt = event.eventTime
                gestureActive = true
                if (org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive) {
                    glassTouchLight.press(x, y)
                }
                slideHold.down(event.rawX, event.rawY, SystemClock.uptimeMillis())
                val imeAtDown = imeService()
                if (imeAtDown != null) {
                    pressConnection = imeAtDown.currentInputConnection
                    pressSession = imeAtDown.inputSessionId
                } else {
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
                        delay(KeyGesturePolicy.LONG_PRESS_MS)
                        // M-22: the finger may still be down while the editor/host changed.
                        if (!gestureActive || !isAttachedToWindow || !isShown) return@launch
                        if (!pressStillCurrent()) return@launch
                        if (deferClickForDoubleTap) typingOrder?.beforeNonTap(this@CustomGestureView)
                        if (longPressFeedbackEnabled) {
                            emitKeyHaptic(longPress = true)
                        }
                        holdReached = true
                        cancelRepeatedKey()
                        longPressTriggered = performLongClick()
                        // A held menu must not block ordinary taps until the finger finally lifts.
                        typingPress?.finish()
                        typingPress = null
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
                        if (deferClickForDoubleTap) typingOrder?.beforeNonTap(this@CustomGestureView)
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
                val customSwipe = pressCurrent && handleBoundSwipe(event, true)
                if (!pressCurrent) dispatchGestureEvent(GestureType.Cancel, x, y)
                else if (!customSwipe && !clearFired) dispatchGestureEvent(GestureType.Up, x, y)
                // A stationary space hold has no default action, including on release.
                // Explicit holds and swipes have already had a chance to handle the gesture.
                val heldSpace = (id == org.fcitx.fcitx5.android.R.id.button_space ||
                    id == org.fcitx.fcitx5.android.R.id.button_space_right ||
                    id == org.fcitx.fcitx5.android.R.id.button_mini_space) &&
                    event.eventTime - pressStartedAt >= KeyGesturePolicy.LONG_PRESS_MS
                val shouldPerformClick = pressCurrent && !customSwipe && !heldSpace && !(touchMovedOutside ||
                        longPressTriggered ||
                        repeatStarted ||
                        swipeRepeatTriggered ||
                        gestureConsumed)
                val ordered = typingPress
                typingPress = null
                val owner = pressConnection
                val session = pressSession
                if (!shouldPerformClick) cancelRepeatedKey()
                else if (repeatedKey?.empty == true) repeatedKey = null
                resetState()
                if (ordered != null) {
                    if (!shouldPerformClick) ordered.finish()
                    else if (deferClickForDoubleTap) {
                        val delay = KeyGesturePolicy.DOUBLE_TAP_MS
                        val timeout = ordered.customTap(
                            this, SystemClock.uptimeMillis(), delay,
                            current = { isEnabled && isAttachedToWindow && isShown && pressStillCurrent(owner, session) },
                            single = {
                                onPlainTap?.invoke(x, y)
                                performClick()
                            },
                            multiple = { gesture ->
                                if (gesture == KeyGesture.DOUBLE) onDoubleTapListener?.invoke(this)
                                else bindings?.dispatch(gesture)
                            },
                            sequence = bindings?.taps
                        )
                        if (timeout != null) postDelayed(timeout, delay)
                    } else ordered.finish {
                        // This view may have received another DOWN while a previous thumb was held.
                        // Guard the original editor and deliver its touch evidence with its key.
                        if (isEnabled && pressStillCurrent(owner, session)) {
                            onPlainTap?.invoke(x, y)
                            performClick()
                        }
                    }
                    return true
                }
                if (shouldPerformClick) {
                    if (!doubleTapEnabled) onPlainTap?.invoke(x, y)
                    if (doubleTapEnabled) {
                        val now = SystemClock.uptimeMillis()
                        if (maybeDoubleTap && now - lastClickTime <= KeyGesturePolicy.DOUBLE_TAP_MS) {
                            maybeDoubleTap = false
                            onDoubleTapListener?.invoke(this)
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
                if (handleBoundSwipe(event, false)) return true
                if (!holdReached && !repeatStarted) trackClear(event)
                if (clearFired) return true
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
                if (!swipeEnabled || longPressTriggered || repeatStarted) return true
                val countX = consumeSwipe(x, SwipeAxis.X)
                val countY = consumeSwipe(y, SwipeAxis.Y)
                if (deferClickForDoubleTap && (countX != 0 || countY != 0)) typingOrder?.beforeNonTap(this)
                dispatchGestureEvent(GestureType.Move, x, y, countX, countY)
                swipeLastX = x
                swipeLastY = y

                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelRepeatedKey()
                typingPress?.finish()
                typingPress = null
                gestureActive = false
                glassTouchLight.release()
                isPressed = false
                dispatchGestureEvent(GestureType.Cancel, event.x, event.y)
                resetState()
                // reset double tap state on cancel
                if (doubleTapEnabled) {
                    maybeDoubleTap = false
                    lastClickTime = 0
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
        typingOrder?.clear()
        cancelRepeatedKey()
        typingPress = null
        glassTouchLight.stop()
        if (gestureActive) {
            gestureActive = false
            dispatchGestureEvent(GestureType.Cancel, swipeLastX, swipeLastY)
        }
        resetState()
        super.onDetachedFromWindow()
    }

    companion object {
        const val RepeatInterval = 50L
    }
}
