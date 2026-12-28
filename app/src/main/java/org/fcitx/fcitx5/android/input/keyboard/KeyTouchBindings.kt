// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.TapSequence
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.GestureType
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupPreset
import org.fcitx.fcitx5.android.input.popup.fixedPopupFocusColumn
import org.fcitx.fcitx5.android.input.popup.popupUsesLiteralCommit
import splitties.dimensions.dp

/** Number and symbol pages use the same selection, cancel and hold rules as the text layout. */
internal fun KeyView.installDeleteDrag(inPager: Boolean = false, action: (KeyAction) -> Unit) {
    leftSwipeHoldEnabled = true
    onLeftSwipeHoldListener = { action(KeyAction.ClearAllTextAction) }
    swipeEnabled = true
    swipeRepeatEnabled = true
    swipeThresholdX = dp(CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP)
    swipeThresholdY = dp(800f)
    repeatIntervalProvider = { heldMs -> BackspaceRepeatCurve.intervalMs(heldMs) }
    onGestureListener = CustomGestureView.OnGestureListener { view, event ->
        when (event.type) {
            GestureType.Down -> {
                if (inPager) view.parent?.requestDisallowInterceptTouchEvent(true)
                action(KeyAction.BackspaceGestureStartAction)
            }
            GestureType.Move -> if (event.countX != 0) {
                action(KeyAction.MoveSelectionAction(event.countX))
                if (AppPrefs.getInstance().keyboard.hapticOnRepeat.getValue()) InputFeedbacks.hapticFeedback(view)
                return@OnGestureListener true
            }
            GestureType.Up -> action(KeyAction.DeleteSelectionAction(event.totalX))
            GestureType.Cancel -> action(KeyAction.CancelBackspaceGestureAction)
        }
        false
    }
}

/** One instance per changed key. Keep the original KeyDef, including its native type and actions. */
internal class KeyTouchBindings(
    private val view: KeyView,
    private val def: KeyDef,
    private val overrides: Map<KeyGesture, KeyBinding>,
    private val action: (KeyAction) -> Unit,
    private val popup: (PopupAction) -> Unit,
    private val inPager: Boolean = false,
    private val fromPopup: (KeyAction) -> Unit = action
) {
    private val space = def is SpaceKey || def is MiniSpaceKey
    private val selection = def is BackspaceKey
    private val hasDiagonal = overrides.keys.any { it in KeyGesturePolicy.diagonals }
    // Native Caps keeps its immediate single-click behavior unless a sequence is customized.
    val taps = if (TapSequence.hasBinding(overrides))
        TapSequence(overrides, nativeDouble = def.behaviors.any { it is KeyDef.Behavior.DoubleTap })
    else null
    private val density = view.resources.displayMetrics.density
    private var originX = 0f
    private var originY = 0f
    private var customPanel = false
    var claimed: KeyGesture? = null
        private set

    fun down(x: Float, y: Float) {
        originX = x
        originY = y
        claimed = null
        customPanel = false
        // If horizontal swipes are assigned here, keep the symbol pager from stealing them.
        if (inPager && (hasDiagonal || KeyGesture.LEFT in overrides || KeyGesture.RIGHT in overrides)) {
            view.parent?.requestDisallowInterceptTouchEvent(true)
        }
    }

    /** Check the direction without claiming it or changing the live swipe distance. */
    fun reservesStroke(dx: Float, dy: Float): Boolean =
        KeyGesturePolicy.direction(dx, dy, 0f, space || selection, overrides.keys) in overrides.keys

    fun claim(x: Float, y: Float): KeyGesture? {
        val direction = KeyGesturePolicy.direction(x - originX, y - originY, density, space || selection, overrides.keys)
        return direction?.takeIf { overrides.containsKey(it) }?.also { claimed = it }
    }

    fun pendingDiagonal(x: Float, y: Float): Boolean = hasDiagonal &&
        KeyGesturePolicy.diagonalLane(x - originX, y - originY, overrides.keys) != null

    fun takesCursorDrag(dx: Float, dy: Float): Boolean = claimed != null ||
        overrides.containsKey(if (dx < 0) KeyGesture.LEFT else KeyGesture.RIGHT) ||
        (hasDiagonal && KeyGesturePolicy.diagonalLane(dx, dy, overrides.keys) != null)

    /** A swapped gesture dispatches the original behaviour directly, never another override. */
    private fun original(gesture: KeyGesture) {
        val builtIn = def.behaviors.firstNotNullOfOrNull { behavior ->
            when (behavior) {
                is KeyDef.Behavior.Press -> behavior.action.takeIf { gesture == KeyGesture.TAP }
                is KeyDef.Behavior.LongPress -> behavior.action.takeIf { gesture == KeyGesture.HOLD }
                is KeyDef.Behavior.DoubleTap -> behavior.action.takeIf { gesture == KeyGesture.DOUBLE }
                is KeyDef.Behavior.Swipe -> {
                    val direction = AppPrefs.getInstance().keyboard.swipeSymbolDirection.getValue()
                    val count = when (gesture) {
                        KeyGesture.UP -> -1
                        KeyGesture.DOWN -> 1
                        else -> 0
                    }
                    behavior.action.takeIf { count != 0 && direction.checkY(count) }
                }
                is KeyDef.Behavior.Repeat -> null
            }
        }
        if (builtIn != null) return action(builtIn)
        when {
            space && gesture == KeyGesture.UP -> action(KeyAction.VoiceAction)
            def is SpaceKey && (gesture == KeyGesture.LEFT || gesture == KeyGesture.RIGHT) -> {
                val sym = if (gesture == KeyGesture.LEFT) FcitxKeyMapping.FcitxKey_Left
                    else FcitxKeyMapping.FcitxKey_Right
                action(KeyAction.SymAction(KeySym(sym)))
            }
            selection && gesture == KeyGesture.STAY -> action(KeyAction.ClearAllTextAction)
            selection && gesture == KeyGesture.RIGHT -> view.shrinkSelection()
            selection && gesture == KeyGesture.LEFT -> {
                action(KeyAction.BackspaceGestureStartAction)
                action(KeyAction.MoveSelectionAction(-1))
                action(KeyAction.DeleteSelectionAction(-1))
            }
            gesture == KeyGesture.HOLD -> {
                // A released tap/flick cannot keep a popup captured. Commit its primary choice.
                val panel = def.popup?.filterIsInstance<KeyDef.Popup.Keyboard>()?.firstOrNull() ?: return
                val keys = panel.keys ?: PopupPreset[panel.label.lowercase()] ?: return
                val primary = keys.getOrNull(fixedPopupFocusColumn(keys) ?: 0) ?: return
                // Match PopupKeyboardUi so native punctuation follows the current language.
                fromPopup(if (panel.keys != null || popupUsesLiteralCommit(primary))
                    KeyAction.CommitAction(primary) else KeyAction.FcitxKeyAction(primary))
            }
        }
    }

    fun dispatch(gesture: KeyGesture) {
        when (val rule = overrides[gesture]) {
            is KeyBinding.Original -> original(rule.gesture)
            null -> original(gesture)
            else -> KeyBindings.action(rule)?.let(::deliver)
        }
    }

    private fun deliver(value: KeyAction) {
        if (value is KeyAction.CommitAction) fromPopup(value) else action(value)
    }

    /** Picker pages recycle their views. Call only after the page has restored native listeners. */
    fun install() {
        view.bindings = this
        view.orderedTap = true
        if (KeyGesture.TAP in overrides) {
            view.onPlainTap = { _, _ -> org.fcitx.fcitx5.android.input.candidates.KeyTouchEvidence.clear() }
            view.setOnClickListener { dispatch(KeyGesture.TAP) }
        }
        overrides[KeyGesture.DOUBLE]?.let { rule ->
            view.doubleTapEnabled = rule != KeyBinding.Off
            view.deferClickForDoubleTap = view.doubleTapEnabled
            view.onDoubleTapListener = { dispatch(KeyGesture.DOUBLE) }
        }
        if (taps?.enabled == true) {
            view.doubleTapEnabled = true
            view.deferClickForDoubleTap = true
        }
        overrides[KeyGesture.HOLD]?.let { hold ->
            // In particular a reassigned delete hold must never also start repeat.
            view.repeatEnabled = false
            view.setOnLongClickListener {
                if (hold is KeyBinding.Symbols && hold.items.size > 1) {
                    customPanel = true
                    val panel = KeyDef.Popup.Keyboard(hold.items.first(), hold.items.toTypedArray())
                    popup(PopupAction.ShowKeyboardAction(view.id, panel, view.bounds))
                    false
                } else {
                    view.deliverBound { dispatch(KeyGesture.HOLD) }
                    true
                }
            }
            if (hold is KeyBinding.Symbols && hold.items.size > 1) {
                val native = view.onGestureListener
                view.swipeEnabled = true
                view.onGestureListener = CustomGestureView.OnGestureListener { v, event ->
                    if (!customPanel) return@OnGestureListener native?.onGesture(v, event) ?: false
                    when (event.type) {
                        CustomGestureView.GestureType.Move ->
                            popup(view.popupFocus(event.x, event.y))
                        CustomGestureView.GestureType.Up, CustomGestureView.GestureType.Cancel -> {
                            if (event.type == CustomGestureView.GestureType.Up) {
                                val trigger = PopupAction.TriggerAction(view.id)
                                popup(trigger)
                                trigger.outAction?.let(::deliver)
                            }
                            customPanel = false
                            popup(PopupAction.DismissAction(view.id))
                        }
                        else -> Unit
                    }
                    true
                }
            }
        }
        if (selection && KeyGesture.STAY in overrides) {
            view.leftSwipeHoldEnabled = overrides[KeyGesture.STAY] != KeyBinding.Off
            view.onLeftSwipeHoldListener = { view.deliverBound { dispatch(KeyGesture.STAY) } }
        }
    }
}
