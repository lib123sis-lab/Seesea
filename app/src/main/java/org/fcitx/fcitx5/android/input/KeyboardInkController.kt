/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input


import android.view.MotionEvent
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.handwriting.KeyboardHandwritingOverlay
import org.fcitx.fcitx5.android.input.handwriting.KeyboardInkStart
import org.fcitx.fcitx5.android.input.keyboard.KeyView
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.toolbar.LiftBar
import org.fcitx.fcitx5.android.input.wm.InputWindowManager

/** Owns pending samples and the handwriting overlay for one keyboard host. */
internal class KeyboardInkController(
    private val host: InputView,
    private val keyboardWindow: KeyboardWindow,
    private val windowManager: InputWindowManager,
    private val preeditEmptyState: PreeditEmptyStateComponent,
    private val kawaiiBar: KawaiiBarComponent,
    private val popup: PopupComponent,
    private val keyboardHeightDragHandle: KeyboardHeightDragHandle,
    private val bottomPaddingSpace: LiftBar,
    private val touchSlopPx: Int,
    // Replay directly to the view tree, bypassing gesture arbitration.
    private val replay: (MotionEvent) -> Boolean
) {
    private val context get() = host.context
    private val keyboardView get() = host.keyboardView
    private var keyboardHandwriting: KeyboardHandwritingOverlay? = null
    val isOpen get() = keyboardHandwriting?.isOpen == true

    private val inkModes by lazy { KeyboardModeStore.of(context) }
    private var inkKeyboardAdded = false
    private val inkModeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == KeyboardModeStore.KEY_ENABLED) {
            inkKeyboardAdded = inkModes.snapshot().handwritingAdded
            bottomPaddingSpace.refresh()
            if (!inkKeyboardAdded) {
                reset()
                keyboardHandwriting?.close()
            }
        }
    }

    fun attach(refreshHandle: () -> Unit) {
        inkModes.addListener(inkModeListener)
        refreshHandle()
        inkKeyboardAdded = inkModes.snapshot().handwritingAdded
    }

    fun detach() {
        inkModes.removeListener(inkModeListener)
        reset()
    }

    fun close() { keyboardHandwriting?.close() }

    fun onEditorStateChanged() { keyboardHandwriting?.onEditorStateChanged() }
    fun onScriptChanged() { keyboardHandwriting?.onScriptChanged() }

    private val inkTiming = KeyboardInkStart()
    private var inkKey: KeyView? = null
    private var inkStart: MotionEvent? = null
    private var inkTrail: MotionEvent? = null
    private val inkLocation = IntArray(2)

    // The glass grip straddles the top row. Its DOWN must stay with the handle
    // even if a long drag would otherwise start a handwriting stroke.
    private fun touchesHeightGrip(x: Float, y: Float): Boolean {
        val grip = keyboardHeightDragHandle
        if (!grip.isEnabled || !grip.isShown) return false
        grip.getLocationInWindow(inkLocation)
        return x >= inkLocation[0] && x < inkLocation[0] + grip.width * keyboardView.scaleX &&
            y >= inkLocation[1] && y < inkLocation[1] + grip.height * keyboardView.scaleY
    }

    private fun forgetInkStart() {
        inkKey = null
        inkStart?.recycle()
        inkStart = null
        inkTrail?.recycle()
        inkTrail = null
    }

    fun reset() {
        inkTiming.reset()
        forgetInkStart()
    }

    // Preserve the start of a curved stroke during the short intent check. Retain only
    // one pending MOVE with its historical samples until the current pointer is resolved.
    private fun keepInkMove(event: MotionEvent) {
        val trail = inkTrail
        if (trail == null) {
            inkTrail = MotionEvent.obtain(event)
            return
        }
        for (i in 0 until event.historySize) {
            trail.addBatch(event.getHistoricalEventTime(i), event.getHistoricalX(i), event.getHistoricalY(i),
                event.getHistoricalPressure(i), event.getHistoricalSize(i), event.metaState)
        }
        trail.addBatch(event.eventTime, event.x, event.y, event.pressure, event.size, event.metaState)
    }

    fun observe(event: MotionEvent, resizing: Boolean) {
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> reset()
            MotionEvent.ACTION_UP -> inkTiming.finish(event.eventTime)
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE) forgetInkStart()
        val start = inkStart
        val origin = inkKey
        if (start != null && origin != null && event.actionMasked == MotionEvent.ACTION_MOVE) {
            val dx = event.x - start.x
            val dy = event.y - start.y
            val elapsed = event.eventTime - start.eventTime
            // Floating-window edges are armed on DOWN, before a fast first MOVE.
            if (event.pointerCount != 1 || resizing ||
                elapsed >= KeyboardInkStart.MAX_MS ||
                !origin.isShown || origin.gestureLocked || !preeditEmptyState.isEmpty ||
                keyboardWindow.hasLocalInput || !windowManager.isMainKeyboard) {
                forgetInkStart()
            } else if (!inkTiming.ready(dx, dy, elapsed, context.resources.displayMetrics.density, touchSlopPx)) {
                keepInkMove(event)
            } else {
                // Keep taps and long presses on the keys. Transfer a stroke to the ink pad.
                if (origin.bindings?.reservesStroke(dx, dy) != true && openInk()) {
                    inkTiming.reset()
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    replay(cancel)
                    cancel.recycle()
                    popup.dismissAll()
                    replay(start)
                    inkTrail?.let { replay(it) }
                }
                forgetInkStart()
            }
        }
    }

    fun onDown(event: MotionEvent) {
        val tool = event.getToolType(0)
        if ((tool != MotionEvent.TOOL_TYPE_STYLUS && tool != MotionEvent.TOOL_TYPE_FINGER) ||
            !inkKeyboardAdded || isOpen || keyboardWindow.hasLocalInput || !windowManager.isMainKeyboard ||
            !InputToolPreferences.handwritingOnKeyboard(context) ||
            !InputToolPreferences.enabled(context, InputToolPreferences.Tool.HANDWRITING)) return

        val key = keyboardWindow.activeKeyboard ?: return
        if (key !is TextKeyboard && key !is NineKeySentenceKeyboard) return
        host.getLocationInWindow(inkLocation)
        val x = event.x + inkLocation[0]
        val y = event.y + inkLocation[1]
        key.getLocationInWindow(inkLocation)
        val localX = (x - inkLocation[0]) / keyboardView.scaleX
        val localY = (y - inkLocation[1]) / keyboardView.scaleY
        if (localX < 0 || localX >= key.width || localY < 0 || localY >= key.bottomRowTop ||
            (localY < keyboardHeightDragHandle.height && touchesHeightGrip(x, y))) return

        val hit = key.handwritingKeyAt(localX, localY)
        if (hit?.id == R.id.button_backspace) return
        if (tool == MotionEvent.TOOL_TYPE_STYLUS) {
            openInk()
        } else if (hit != null) {
            inkTiming.begin(event.eventTime)
            // Consult local state on DOWN. Only check the engine when a stroke starts.
            if (preeditEmptyState.isEmpty && PreeditLifecycle.lastShownPreedit.isNullOrEmpty() &&
                NineKeyLocalCandidates.preedit().isNullOrEmpty()) {
                inkKey = hit
                inkStart = MotionEvent.obtain(event)
            }
        }
    }

    private fun openInk(): Boolean {
        val overlay = keyboardHandwriting ?: KeyboardHandwritingOverlay(
            host.service, keyboardWindow.handwritingOverlayHost, kawaiiBar.view, kawaiiBar::showLocalStrip, host.theme,
            { pad, x, y ->
                keyboardWindow.activeKeyboard?.let { keyboard ->
                    val padLocation = IntArray(2).also(pad::getLocationInWindow)
                    val keyLocation = IntArray(2).also(keyboard::getLocationInWindow)
                    keyboard.handwritingTapTarget(
                        x + (padLocation[0] - keyLocation[0]) / keyboardView.scaleX,
                        y + (padLocation[1] - keyLocation[1]) / keyboardView.scaleY,
                    )
                }
            },
            { keyboardWindow.activeKeyboard?.bottomRowTop ?: 0 },
            { windowManager.isMainKeyboard }, { preeditEmptyState.isEmpty }
        ).also { keyboardHandwriting = it }
        return overlay.open()
    }
}
