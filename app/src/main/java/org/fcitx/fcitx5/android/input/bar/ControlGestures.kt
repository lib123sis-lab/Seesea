// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.annotation.SuppressLint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.keycustom.BindingCodec
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.keycustom.KeyDescriptions
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.TapSequence
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.keyboard.KeyGesturePolicy
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupComponent

/**
 * Touch routing for fixed controls outside the letter matrix. An untouched key keeps its existing
 * gesture implementation. Programmatic calls to performClick still invoke the original tool, so
 * dispatching a shortcut to its own toolbar icon cannot recursively dispatch the binding.
 */
internal class ControlGestures(
    private val service: FcitxInputMethodService,
    private val popup: PopupComponent,
    private val dispatch: (KeyBinding) -> Boolean,
    private val flushKeyboard: () -> Unit
) {
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val density = service.resources.displayMetrics.density
    private val threshold = BarGesturePolicy.threshold(slop, density)
    // The deadline must still release a deferred candidate row when its child is recycled.
    private val timer by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }
    private var waiting: Target? = null
    private var generation = 0L
    // Binding changes recreate this controller. Resolve the shared gestures once, even while
    // candidates are changing on each keystroke.
    private val words = KeyRef("bar", "words")
    private val wordSuffix by lazy(LazyThreadSafetyMode.NONE) {
        KeyDescriptions.gestureSuffix(service, words, KeyBindings.forKey(service, words))
    }

    fun beforeDown(event: MotionEvent) {
        val pending = waiting ?: return
        when {
            !pending.valid() -> pending.drop()
            !pending.contains(event) || pending.expired(event.eventTime) -> pending.flush()
        }
    }

    fun waitingFor(key: KeyRef) = waiting?.key == key

    // The independent nine-key preedit and hardware keys bypass the IME touch dispatcher.
    fun beforeExternalKey() {
        flushKeyboard()
        waiting?.flush()
    }

    fun clear() {
        generation++
        waiting?.drop()
    }

    /** A slide ending on a tool is equivalent to one tap, including its reassigned action. */
    fun slideTap(key: KeyRef, beforeCustom: () -> Unit, original: (KeyGesture) -> Unit) {
        if (KeyBindings.handleMode(service, key) == HandleMode.OFF) return
        when (val binding = KeyBindings.forKey(service, key)[KeyGesture.TAP]) {
            null -> original(KeyGesture.TAP)
            is KeyBinding.Original -> original(binding.gesture)
            else -> {
                beforeCustom()
                dispatch(binding)
            }
        }
    }

    /** Keep TalkBack steppers and the original drag implementation. Only stationary presses
     * can have bindings. An invisible handle is still an accessible drag target. */
    fun bindHandle(view: View, key: KeyRef, dragSlop: Int) {
        require(HandleMode.isHandle(key))
        bind(view, key, original = {}, handleSlop = dragSlop)
        val bindings = BarGesturePolicy.handleBindings(KeyBindings.forKey(view.context, key))
        view.contentDescription = KeyDescriptions.describe(view.context, key, view.contentDescription, bindings)
        for (gesture in bindings.keys) {
            fun perform(): Boolean {
                if (!view.isEnabled || !view.isShown) return false
                beforeExternalKey()
                return KeyBindings.forKey(view.context, key)[gesture]?.let(dispatch) == true
            }
            when (gesture) {
                KeyGesture.TAP -> {
                    view.isClickable = true
                    ViewCompat.replaceAccessibilityAction(view, AccessibilityActionCompat.ACTION_CLICK,
                        view.context.getString(R.string.keymap_tap)) { _, _ -> perform() }
                }
                KeyGesture.HOLD -> {
                    view.isLongClickable = true
                    ViewCompat.replaceAccessibilityAction(view, AccessibilityActionCompat.ACTION_LONG_CLICK,
                        view.context.getString(R.string.keymap_hold)) { _, _ -> perform() }
                }
                else -> ViewCompat.addAccessibilityAction(view,
                    view.context.getString(R.string.key_ext_taps, gesture.tapCount)) { _, _ -> perform() }
            }
        }
    }

    fun refreshHandle(view: View, key: KeyRef): HandleMode {
        val mode = KeyBindings.handleMode(view.context, key)
        view.isEnabled = mode != HandleMode.OFF
        view.importantForAccessibility = if (view.isEnabled) View.IMPORTANT_FOR_ACCESSIBILITY_YES
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        return mode
    }

    companion object {
        /** Preserve geometry for blind taps. A tiny non-zero alpha keeps invisible controls
         * reachable with TalkBack while rounding to zero at 8-bit display precision. */
        internal fun applyMode(view: View, mode: HandleMode, face: View = view) {
            view.isEnabled = mode != HandleMode.OFF
            view.importantForAccessibility = if (view.isEnabled) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            face.alpha = when (mode) {
                HandleMode.ENABLED -> 1f
                HandleMode.HIDDEN -> .001f
                HandleMode.OFF -> 0f
            }
        }

        private fun pressTool(view: View) {
            InputFeedbacks.hapticFeedback(view)
            InputFeedbacks.soundEffect(InputFeedbacks.SoundEffect.Standard)
        }

        // Panels accept a tap only after the final session and button-state checks.
        fun View.onPanelClick(
            sound: InputFeedbacks.SoundEffect = InputFeedbacks.SoundEffect.Standard,
            accept: () -> Boolean = { true },
            action: () -> Unit
        ) {
            useKeyboardFeedback(this)
            InputFeedbacks.bindPressHaptic(this)
            setOnClickListener {
                if (accept()) {
                    InputFeedbacks.soundEffect(sound)
                    action()
                }
            }
        }

        private fun useKeyboardFeedback(view: View) {
            // A forwarded performClick must not play Android's click sound after the original press.
            view.isSoundEffectsEnabled = false
            view.isHapticFeedbackEnabled = false
        }

        /** Plain controls without a gesture binding, such as the page key and translation speaker. */
        @SuppressLint("ClickableViewAccessibility")
        fun bindPlainTool(view: View) {
            if (view is CustomGestureView) return // Already handles its own touch feedback.
            useKeyboardFeedback(view)
            view.setOnTouchListener { target, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) pressTool(target)
                false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bind(
        view: View,
        key: KeyRef,
        original: ((KeyGesture) -> Unit)? = null,
        native: ((MotionEvent) -> Boolean)? = null,
        capture: (() -> Unit)? = null,
        current: (() -> Boolean)? = null,
        finish: (() -> Unit)? = null,
        slide: CandidateToolRow? = null,
        beforeCustom: (() -> Unit)? = null,
        onSettled: (() -> Unit)? = null,
        handleSlop: Int? = null,
        itemContent: View? = null
    ) {
        // The handles own a separate indicator. The whole word strip, including its dividers
        // and pager, applies the mode once instead of re-reading it for every recycled chip.
        if (handleSlop == null && key != words)
            applyMode(view, KeyBindings.handleMode(view.context, key), itemContent ?: view)
        view.setOnTouchListener(Target(view, key, original, native, capture, current, finish, slide, beforeCustom, onSettled, handleSlop))
        // Grips filter out drag gestures. Shortcuts supply their own name when their icon changes.
        if (handleSlop != null || key in BindingCodec.liftKeys) return
        if (key == words) {
            // The adapter has just restored the candidate, position and correction confidence.
            // Keep RecyclerView's item delegate and its existing long-click action intact.
            if (wordSuffix.isNotEmpty()) view.contentDescription = TextUtils.concat(view.contentDescription, wordSuffix)
            return
        }
        val rules = KeyBindings.forKey(view.context, key)
        if (rules.isEmpty()) return
        if (itemContent != null) {
            // The grid adapter restores the native name on every bind. Keep its item delegate.
            view.contentDescription = KeyDescriptions.describe(view.context, key, view.contentDescription, rules)
            return
        }
        // Layout, appearance and expand/collapse labels can change after binding. Read the
        // current label at announcement time so the custom gestures never replace those updates.
        ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.contentDescription = KeyDescriptions.describe(host.context, key, info.contentDescription, rules)
            }
        })
    }

    private inner class Target(
        val view: View,
        val key: KeyRef,
        val original: ((KeyGesture) -> Unit)?,
        val native: ((MotionEvent) -> Boolean)?,
        val capture: (() -> Unit)?,
        val current: (() -> Boolean)?,
        val finish: (() -> Unit)?,
        val slide: CandidateToolRow?,
        val beforeCustom: (() -> Unit)?,
        val onSettled: (() -> Unit)?,
        val handleSlop: Int?
    ) : View.OnTouchListener {
        private val tool = BarGesturePolicy.isToolKey(key)
        init {
            if (tool) useKeyboardFeedback(view)
        }

        private var map = emptyMap<KeyGesture, KeyBinding>()
        private var taps: TapSequence? = null
        private var deadline = 0L
        private var tracking = false
        private var owner = MotionEvent.INVALID_POINTER_ID
        private var draining = false
        private var fired = false
        private var sliding = false
        private var claimed: KeyGesture? = null
        private var startedAt = -1L
        private var symbolsId = View.NO_ID
        private var moved = false
        private var x = 0f
        private var y = 0f
        private var session = -1L
        private var connection: android.view.inputmethod.InputConnection? = null

        fun contains(e: MotionEvent): Boolean {
            val p = IntArray(2)
            view.getLocationOnScreen(p)
            return Rect(p[0], p[1], p[0] + view.width, p[1] + view.height)
                .contains(e.rawX.toInt(), e.rawY.toInt())
        }

        fun valid() = startedAt == generation && session == service.inputSessionId &&
            connection === service.currentInputConnection && view.isAttachedToWindow &&
            view.isShown && view.isEnabled && current?.invoke() != false

        private fun action(gesture: KeyGesture) {
            if (!valid()) return
            val binding = map[gesture]
            if (binding != null && binding !is KeyBinding.Original) {
                if (gesture == KeyGesture.HOLD && binding is KeyBinding.Symbols && binding.items.size > 1) {
                    showSymbols(binding.items)
                } else {
                    beforeCustom?.invoke()
                    dispatch(binding)
                }
                return
            }
            val source = (binding as? KeyBinding.Original)?.gesture ?: gesture
            if (original != null) original.invoke(source)
            else when (source) {
                KeyGesture.TAP -> view.performClick()
                KeyGesture.HOLD -> view.performLongClick()
                KeyGesture.UP -> slide?.show()
                else -> Unit
            }
        }

        private fun showSymbols(items: List<String>) {
            if (!popup.root.isAttachedToWindow) return
            // Translate the pressed cell to the IME window, including on a floating keyboard.
            val origin = IntArray(2).also { popup.root.getLocationOnScreen(it) }
            val offset = IntArray(2).also { popup.root.getLocationInWindow(it) }
            val cell = IntArray(2).also { view.getLocationOnScreen(it) }
            val left = cell[0] - origin[0] + offset[0]
            val top = cell[1] - origin[1] + offset[1]
            val visible = Rect()
            if (!view.getGlobalVisibleRect(visible)) return
            val rect = Rect(left, top, left + visible.width(), top + visible.height())
            val keyboard = KeyDef.Popup.Keyboard(items.first(), items.toTypedArray())
            symbolsId = View.generateViewId()
            popup.listener.onPopupAction(PopupAction.ShowKeyboardAction(symbolsId, keyboard, rect))
        }

        private fun hideSymbols() {
            if (symbolsId == View.NO_ID) return
            popup.listener.onPopupAction(PopupAction.DismissAction(symbolsId))
            symbolsId = View.NO_ID
        }

        private fun pickSymbol() {
            val trigger = PopupAction.TriggerAction(symbolsId)
            popup.listener.onPopupAction(trigger)
            hideSymbols()
            val text = (trigger.outAction as? KeyAction.CommitAction)?.text ?: return
            beforeCustom?.invoke()
            dispatch(KeyBinding.Text(text))
        }

        private val timeout = Runnable { flush() }

        fun expired(now: Long) = now > deadline

        private fun releaseTimer() {
            waiting = null
            timer.removeCallbacks(timeout)
        }

        fun drop() {
            if (waiting !== this) return
            releaseTimer()
            taps?.reset()
            if (!tracking) onSettled?.invoke()
        }

        fun flush() {
            if (waiting !== this) return
            releaseTimer()
            try {
                taps?.flush()?.forEach(::action)
            } finally {
                // During a move/hold the row remains locked until the matching UP/CANCEL.
                if (!tracking) onSettled?.invoke()
            }
        }

        private val hold = Runnable {
            if (tracking && !moved && !fired && valid()) {
                flush()
                fired = true
                if (slide != null && (map[KeyGesture.HOLD] as? KeyBinding.Original)?.gesture == KeyGesture.UP) {
                    sliding = slide.show()
                    fired = !sliding
                } else action(KeyGesture.HOLD)
            }
        }

        private fun tap(now: Long) {
            val sequence = taps
            if (sequence == null || !sequence.enabled) {
                action(KeyGesture.TAP)
                return
            }
            if (waiting !== this) waiting?.flush()
            val completed = sequence.tap()
            if (sequence.pending) {
                waiting = this
                deadline = now + TapSequence.INTERVAL_MS
                timer.postAtTime(timeout, deadline)
            } else {
                if (waiting === this) releaseTimer()
                completed.forEach(::action)
            }
        }

        private fun stop(cancel: Boolean) {
            view.removeCallbacks(hold)
            hideSymbols()
            if (cancel && sliding) slide?.dismiss()
            if (cancel && handleSlop != null && moved && !fired) {
                val cancelDrag = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, x, y, 0)
                try { view.onTouchEvent(cancelDrag) } finally { cancelDrag.recycle() }
            }
            if (cancel) drop()
            tracking = false
            view.isPressed = false
            view.parent?.requestDisallowInterceptTouchEvent(false)
            finish?.invoke()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                // Native gesture keys vibrate themselves unless we intercept the press below.
                if (view !is CustomGestureView) {
                    if (tool) pressTool(view)
                    else if (key.layout == "handwriting") InputFeedbacks.hapticFeedback(view)
                }
                if (tracking) stop(true)
                // A new control interrupts the previous letter run before this press is routed,
                // including the punctuation rail and the in-place candidate tools.
                flushKeyboard()
                draining = false
                if (waiting !== this) waiting?.flush()
                val rules = KeyBindings.forKey(view.context, key)
                val bindings = if (handleSlop == null) rules else BarGesturePolicy.handleBindings(rules)
                if (waiting === this) {
                    // Every new DOWN extends the sequence only if the completed taps still
                    // belong to this exact control, editor and binding snapshot.
                    when {
                        !valid() || map != bindings -> drop()
                        expired(e.eventTime) -> flush()
                        else -> timer.removeCallbacks(timeout)
                    }
                }
                if (map != bindings) {
                    map = bindings
                    taps = if (BarGesturePolicy.multiTapEnabled(bindings))
                        TapSequence(bindings, nativeDouble = key.layout == "bar" && key.id == "t-penguin")
                    else null
                }
                // CustomGestureView emits feedback itself only when DOWN reaches it. Taps,
                // slides and shortcut forwarding can all finish on a different control.
                val intercepted = slide != null || map.isNotEmpty()
                if (intercepted && view is CustomGestureView) {
                    if (tool) pressTool(view)
                    else if (key == words) InputFeedbacks.hapticFeedback(view)
                }
                if (!intercepted) return native?.invoke(e) ?: false
                tracking = true
                owner = e.getPointerId(0)
                fired = false
                moved = false
                sliding = false
                claimed = null
                startedAt = generation
                x = e.rawX
                y = e.rawY
                session = service.inputSessionId
                connection = service.currentInputConnection
                if (waiting !== this) capture?.invoke()
                view.isPressed = true
                view.parent?.requestDisallowInterceptTouchEvent(true)
                // Record the original raw coordinates, but stop feeding the native recognizer
                // if a hold wins. A tap never reaches native UP, so it cannot click twice.
                if (handleSlop != null) view.onTouchEvent(e)
                if (KeyGesture.HOLD in map || (handleSlop == null && (view.isLongClickable || original != null))) {
                    view.postDelayed(hold, KeyGesturePolicy.LONG_PRESS_MS)
                }
                return true
            }
            if (draining) {
                if (e.actionMasked == MotionEvent.ACTION_CANCEL || e.actionMasked == MotionEvent.ACTION_UP)
                    draining = false
                return true
            }
            if (!tracking) return native?.invoke(e) ?: false
            val index = e.findPointerIndex(owner)
            if (e.actionMasked == MotionEvent.ACTION_CANCEL || index < 0 || !valid()) {
                stop(true)
                return true
            }
            // Keep the first finger's gesture alive when another finger rests on the same view.
            if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) return true
            if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && e.actionIndex != index) return true
            val up = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_POINTER_UP
            if (e.actionMasked != MotionEvent.ACTION_MOVE && !up) return true
            draining = e.actionMasked == MotionEvent.ACTION_POINTER_UP
            val rawX = e.rawX + (e.getX(index) - e.x)
            val rawY = e.rawY + (e.getY(index) - e.y)
            if (symbolsId != View.NO_ID) {
                if (up) pickSymbol()
                else popup.listener.onPopupAction(PopupAction.ChangeFocusAction(symbolsId, e.getX(index), e.getY(index)))
            } else if (!fired) {
                val dx = rawX - x
                val dy = rawY - y
                if (handleSlop != null) {
                    if (!moved && BarGesturePolicy.handleMoved(dx, dy, slop, handleSlop)) {
                        moved = true
                        view.removeCallbacks(hold)
                        flush()
                    }
                    if (moved) {
                        if (draining) {
                            val release = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_UP }
                            try { view.onTouchEvent(release) } finally { release.recycle() }
                        } else view.onTouchEvent(e)
                    } else if (up) tap(e.eventTime)
                    if (up) stop(false)
                    return true
                }
                if (!moved && dx * dx + dy * dy > slop * slop) {
                    moved = true
                    view.removeCallbacks(hold)
                    flush()
                }
                val direction = claimed ?: BarGesturePolicy.direction(dx, dy, threshold, map.keys, density)
                if (direction != null && direction in map) claimed = direction
                val remappedUp = direction != null && (map[direction] as? KeyBinding.Original)?.gesture == KeyGesture.UP
                if (slide != null && !sliding && (remappedUp ||
                        BarGesturePolicy.slidesToTools(direction, map.keys, dy <= -maxOf(threshold, density * 20f)))) {
                    sliding = slide.show()
                }
                if (sliding) {
                    // A straight upward swipe leaves tools open. Only releasing over a tool
                    // in the same strip selects it, even if the gesture briefly crossed one.
                    if (slide != null) {
                        val selected = slide.highlight(rawX, rawY)
                        if (up && selected != null) slide.release(selected)
                    }
                } else if (up) {
                    when {
                        direction != null -> action(direction)
                        !moved -> tap(e.eventTime)
                    }
                }
            }
            if (up) stop(false)
            return true
        }
    }
}
