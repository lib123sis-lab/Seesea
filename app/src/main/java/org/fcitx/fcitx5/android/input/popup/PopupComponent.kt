/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.popup

import android.graphics.Rect
import android.view.View
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.fcitx.fcitx5.android.input.broadcast.PunctuationComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.inputView
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import java.util.LinkedList
import kotlin.math.roundToInt

class PopupComponent :
    UniqueComponent<PopupComponent>(), Dependent, ManagedHandler by managedHandler() {

    private val service by manager.inputMethodService()
    private val inputView by manager.inputView()
    private val context by manager.context()
    private val theme by manager.theme()
    private val punctuation: PunctuationComponent by manager.must()

    private val showingEntryUi = HashMap<Int, PopupEntryUi>()
    private val dismissJobs = HashMap<Int, Job>()

    /**
     * A preview bubble is normally dismissed by the key's Up/Cancel event. When that event never
     * arrives (a second finger, an intercepted move, a window swap, or the voice panel covering
     * the keyboard) the bubble stays on screen forever and looks like a stuck key.
     * Capping its lifetime makes a missed event recoverable instead of wedging the keyboard.
     */
    private val previewJobs = HashMap<Int, Job>()
    private val previewMaxMs = 1_500L
    private val freeEntryUi = LinkedList<PopupEntryUi>()

    private val showingContainerUi = HashMap<Int, PopupContainerUi>()

    private val baseKeyBottomMargin by lazy {
        context.dp(ThemeManager.prefs.keyVerticalMargin.getValue())
    }
    // The key border belongs to the scaled keyboard, while the popup root is a full-size sibling.
    private val keyBottomMargin: Int
        get() = (baseKeyBottomMargin * inputView.keyboardView.scaleY).roundToInt()
    private val popupWidth by lazy {
        context.dp(38)
    }
    private val popupHeight by lazy {
        context.dp(116)
    }
    private val popupKeyHeight by lazy {
        context.dp(48)
    }
    private val popupRadius by lazy {
        context.dp(ThemeManager.prefs.keyRadius.getValue()).toFloat()
    }
    private val hideThreshold = 100L

    private val rootLocation = intArrayOf(0, 0)
    private val rootBounds: Rect = Rect()

    val root by lazy {
        context.frameLayout {
            // we want (0, 0) at top left
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            isClickable = false
            isFocusable = false

            addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
                val (x, y) = rootLocation.also { v.getLocationInWindow(it) }
                val width = right - left
                val height = bottom - top
                rootBounds.set(x, y, x + width, y + height)
            }
        }
    }

    private fun showPopup(viewId: Int, content: String, bounds: Rect) {
        // A key event can arrive while the input view is being torn down; adding a child to a
        // detached root then throws IllegalStateException inside ViewGroup.addViewInner.
        if (!root.isAttachedToWindow) return
        // Keep the preference authoritative even if a caller still emits a preview action.
        if (!AppPrefs.getInstance().keyboard.popupOnKeyPress.getValue()) return
        armPreviewTimeout(viewId)
        showingEntryUi[viewId]?.apply {
            dismissJobs[viewId]?.also {
                dismissJobs.remove(viewId)?.cancel()
            }
            lastShowTime = System.currentTimeMillis()
            setText(content)
            return
        }
        val popup = (freeEntryUi.poll()
            ?: PopupEntryUi(context, theme, popupKeyHeight, popupRadius)).apply {
            lastShowTime = System.currentTimeMillis()
            setText(content)
        }
        val attached = root.run {
            runCatching {
                add(popup.root, lParams(popupWidth, popupHeight) {
                    // align popup bottom with key border bottom [^1]
                    topMargin = bounds.bottom - popupHeight - keyBottomMargin
                    leftMargin = (bounds.left + bounds.right - popupWidth) / 2
                    val mode = service.compactKeyboardMode()
                    if (mode == CompactKeyboard.Mode.FLOATING || mode == CompactKeyboard.Mode.ONE_HAND) {
                        // A dragged key can meet any screen edge. Bounds are in window
                        // coordinates, while these margins are relative to the popup root.
                        val maxLeft = (rootBounds.width() - popupWidth).coerceAtLeast(0)
                        val maxTop = (rootBounds.height() - popupHeight).coerceAtLeast(0)
                        val inset = minOf(context.dp(PopupContainerUi.EDGE_INSET_DP), maxLeft / 2)
                        leftMargin = (leftMargin - rootBounds.left).coerceIn(inset, maxLeft - inset)
                        topMargin = (topMargin - rootBounds.top).coerceIn(0, maxTop)
                    }
                })
            }.onFailure { timber.log.Timber.w(it, "Popup preview could not be attached") }.isSuccess
        }
        if (!attached) {
            freeEntryUi.offer(popup)
            return
        }
        showingEntryUi[viewId] = popup
    }

    private fun updatePopup(viewId: Int, content: String) {
        showingEntryUi[viewId]?.setText(content)
    }

    private fun showKeyboard(viewId: Int, keyboard: KeyDef.Popup.Keyboard, bounds: Rect) {
        val keys = keyboard.keys
            ?: PopupPreset[keyboard.label]
            ?: EmojiModifier.produceSkinTones(keyboard.label)
            ?: return
        // The digit panel already highlights the held key. Remove the old preview
        // bubble rather than leaving an empty vertical stem below the selection.
        val digitPanel = keyboard.keys != null && (digitLetterPopup(keys) || keys.contentEquals(arrayOf("0", "1")))
        if (!digitPanel && AppPrefs.getInstance().keyboard.popupOnKeyPress.getValue()) {
            showingEntryUi[viewId]?.setText("") ?: showPopup(viewId, "", bounds)
        } else {
            showingEntryUi[viewId]?.let { dismissPopupEntry(viewId, it) }
        }
        reallyShowKeyboard(viewId, keys, bounds, literal = keyboard.keys != null)
    }

    /**
     * @param literal explicit content (e.g. the digit row's symbol panel) that must be shown and
     * committed as-is, without the native punctuation mapping used for reusable presets.
     */
    private fun reallyShowKeyboard(
        viewId: Int,
        keys: Array<String>,
        bounds: Rect,
        literal: Boolean = false
    ) {
        val labels = if (!literal && punctuation.enabled) {
            Array(keys.size) { punctuation.transform(keys[it]) }
        } else keys
        // Large digit keys have room for square cells. Keep the same focus and slide
        // handling as the alphabet popup, including the inset on a narrow keyboard.
        val digitGroup = literal && keys.size in 2..5 && keys.first().singleOrNull()?.isDigit() == true
        val cellWidth = if (digitGroup && rootBounds.width() > 0)
            minOf(popupKeyHeight, ((rootBounds.width() - context.dp(16)) / keys.size).coerceAtLeast(1))
        else popupWidth
        val keyboardUi = PopupKeyboardUi(
            context,
            theme,
            rootBounds,
            bounds,
            { dismissPopup(viewId) },
            popupRadius,
            cellWidth,
            popupKeyHeight,
            // position popup keyboard higher, because of [^1]
            popupHeight + keyBottomMargin,
            keys,
            labels,
            literal
        )
        showPopupContainer(viewId, keyboardUi)
    }

    private fun showMenu(viewId: Int, menu: KeyDef.Popup.Menu, bounds: Rect) {
        showingEntryUi[viewId]?.let {
            dismissPopupEntry(viewId, it)
        }
        // Dynamic menus are resolved here, where the input context is available, so preference
        // changes are reflected the next time the key is long-pressed.
        val items = menu.itemsProvider?.invoke(context) ?: menu.items
        if (items.isEmpty()) return
        val focusIndex = if (menu.defaultIndex < 0) items.lastIndex else menu.defaultIndex
        val menuUi = PopupMenuUi(
            context,
            theme,
            rootBounds,
            bounds,
            { dismissPopup(viewId) },
            items,
            menu.fixedOrder,
            focusIndex,
        )
        showPopupContainer(viewId, menuUi)
    }

    private fun showPopupContainer(viewId: Int, ui: PopupContainerUi) {
        if (!root.isAttachedToWindow) return
        val attached = root.run {
            runCatching {
                // A long-press grid on a key near the screen edge must not be clipped by the
                // input view. Measure it first, then keep its frame inside rootBounds so every
                // column stays reachable (e.g. the four letters of the 9 key).
                val container = ui.root
                if (rootBounds.width() > 0 && rootBounds.height() > 0) {
                    container.measure(
                        View.MeasureSpec.makeMeasureSpec(rootBounds.width(), View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(rootBounds.height(), View.MeasureSpec.AT_MOST)
                    )
                }
                val fitted = ui.fitToRoot()
                add(container, lParams {
                    leftMargin = fitted.x
                    topMargin = fitted.y
                })
            }.onFailure { timber.log.Timber.w(it, "Popup container could not be attached") }.isSuccess
        }
        if (!attached) return
        showingContainerUi[viewId] = ui
    }

    private fun changeFocus(viewId: Int, x: Float, y: Float): Boolean {
        val container = showingContainerUi[viewId] ?: return false
        // The anchor is already in window pixels. Only the key-local motion still needs scaling.
        val keyboard = inputView.keyboardView
        return container.changeFocus(x * keyboard.scaleX, y * keyboard.scaleY)
    }

    private fun triggerFocused(viewId: Int): KeyAction? {
        return showingContainerUi[viewId]?.onTrigger()
    }

    private fun dismissPopup(viewId: Int) {
        dismissPopupContainer(viewId)
        showingEntryUi[viewId]?.also {
            val timeLeft = it.lastShowTime + hideThreshold - System.currentTimeMillis()
            if (timeLeft <= 0L) {
                dismissPopupEntry(viewId, it)
            } else {
                dismissJobs[viewId] = service.lifecycleScope.launch {
                    delay(timeLeft)
                    dismissPopupEntry(viewId, it)
                    dismissJobs.remove(viewId)
                }
            }
        }
    }

    private fun dismissPopupContainer(viewId: Int) {
        showingContainerUi[viewId]?.also {
            showingContainerUi.remove(viewId)
            root.removeView(it.root)
        }
    }

    /** Restart the hard timeout for [viewId]'s preview bubble (see [previewJobs]). */
    private fun armPreviewTimeout(viewId: Int) {
        previewJobs.remove(viewId)?.cancel()
        previewJobs[viewId] = service.lifecycleScope.launch {
            delay(previewMaxMs)
            previewJobs.remove(viewId)
            showingEntryUi[viewId]?.let { dismissPopupEntry(viewId, it) }
        }
    }

    private fun dismissPopupEntry(viewId: Int, popup: PopupEntryUi) {
        previewJobs.remove(viewId)?.cancel()
        showingEntryUi.remove(viewId)
        root.removeView(popup.root)
        freeEntryUi.add(popup)
    }

    fun dismissAll() {
        // avoid modifying collection while iterating
        previewJobs.forEach { (_, job) ->
            job.cancel()
        }
        previewJobs.clear()
        dismissJobs.forEach { (_, job) ->
            job.cancel()
        }
        dismissJobs.clear()
        // too
        showingContainerUi.forEach { (_, container) ->
            root.removeView(container.root)
        }
        showingContainerUi.clear()
        // too too
        showingEntryUi.forEach { (_, entry) ->
            root.removeView(entry.root)
            freeEntryUi.add(entry)
        }
        showingEntryUi.clear()
    }

    val listener = PopupActionListener { action ->
        with(action) {
            when (this) {
                is PopupAction.ChangeFocusAction -> outResult = changeFocus(viewId, x, y)
                is PopupAction.DismissAction -> dismissPopup(viewId)
                is PopupAction.PreviewAction -> showPopup(viewId, content, bounds)
                is PopupAction.PreviewUpdateAction -> updatePopup(viewId, content)
                is PopupAction.ShowKeyboardAction -> showKeyboard(viewId, keyboard, bounds)
                is PopupAction.ShowMenuAction -> showMenu(viewId, menu, bounds)
                is PopupAction.TriggerAction -> outAction = triggerFocused(viewId)
            }
        }
    }
}
