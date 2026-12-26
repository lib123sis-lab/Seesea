/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.wm

import org.fcitx.fcitx5.android.input.ports.WindowPort
import android.view.View
import org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow
import org.fcitx.fcitx5.android.input.voice.VoiceWindow
import android.widget.FrameLayout
import androidx.transition.Transition
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.design.MotionSpec
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcaster
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.theme
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.must
import org.mechdancer.dependency.minusAssign
import org.mechdancer.dependency.plusAssign
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import timber.log.Timber

class InputWindowManager : UniqueViewComponent<InputWindowManager, FrameLayout>(),
    InputBroadcastReceiver {

    private val context by manager.context()
    private val theme by manager.theme()
    private val events: InputBroadcaster by manager.must()
    private val broadcaster: WindowPort<InputWindow> get() = events
    private lateinit var scope: DynamicScope

    private val essentialWindows = mutableMapOf<EssentialWindow.Key, Pair<InputWindow, View?>>()

    private var currentWindow: InputWindow? = null
    val currentInputWindow: InputWindow? get() = currentWindow
    val isMainKeyboard: Boolean get() = currentWindow is org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
    val hideOrdinaryBar: Boolean get() = currentWindow?.hideOrdinaryBar ?: false
    val additionalHeightPx: Int get() = (currentWindow?.additionalHeightPx ?: 0) + (inkVoice?.first?.additionalHeightPx ?: 0)
    var onAdditionalHeightChanged: (() -> Unit)? = null
    private var currentView: View? = null
    private var inkVoice: Pair<VoiceWindow, View>? = null

    // The board remains attached and owns its strokes while the voice controls are open.
    internal fun openInkVoice(board: HandwritingWindow, language: String, requestedAt: Long) {
        if (currentWindow !== board || inkVoice != null) return
        val voice = VoiceWindow(language, requestedAt, inline = true)
        scope += voice
        try {
            val panel = voice.onCreateView()
            board.showSpeech(panel)
            inkVoice = voice to panel
            voice.onAttached()
            onAdditionalHeightChanged?.invoke()
        } catch (failure: Throwable) {
            if (inkVoice == null) scope -= voice else closeInkVoice()
            throw failure
        }
    }

    internal fun closeInkVoice(owner: VoiceWindow? = null) {
        val (voice, panel) = inkVoice ?: return
        if (owner != null && voice !== owner) return
        inkVoice = null
        try {
            voice.onDetached()
        } finally {
            (panel.parent as? android.view.ViewGroup)?.removeView(panel)
            scope -= voice
            onAdditionalHeightChanged?.invoke()
        }
    }

    private fun prepareAnimation(
        exitAnimation: Transition?,
        enterAnimation: Transition?,
        remove: View,
        add: View
    ) {
        if (!view.isLaidOut || (enterAnimation == null && exitAnimation == null) || MotionSpec.reduceMotion(view.context))
            return
        enterAnimation?.addTarget(add)
        exitAnimation?.addTarget(remove)
        TransitionManager.beginDelayedTransition(view, TransitionSet().apply {
            enterAnimation?.let { addTransition(it) }
            exitAnimation?.let { addTransition(it) }
            duration = 100
        })
    }

    /**
     * Associate essential window with its key and add it to scope
     * If [createView] is `true`, the view will be created immediately.
     * Otherwise, it will be created on first attach
     */
    @Suppress("BOUNDS_NOT_ALLOWED_IF_BOUNDED_BY_TYPE_PARAMETER")
    fun <W : InputWindow, E : EssentialWindow, R> addEssentialWindow(
        window: R,
        createView: Boolean = false
    ) where R : W, R : E {
        if (window.key in essentialWindows) {
            if (essentialWindows[window.key]!!.first === window)
                Timber.d("Skip adding essential window $window")
            else
                throw IllegalStateException("${window.key} is already occupied")
        }
        scope += window
        val view = if (createView) window.onCreateView() else null
        essentialWindows[window.key] = window to view
    }

    fun getEssentialWindow(windowKey: EssentialWindow.Key) =
        essentialWindows[windowKey]?.first
            ?: throw IllegalArgumentException("Unable to find essential window associated with $windowKey")

    /**
     * Attach an essential window by key
     * IMPORTANT: the window key must be known,
     * i.e. the essential window should be added first via [addEssentialWindow].
     * Moreover, [attachWindow] can also add the essential window with key.
     */
    fun attachWindow(windowKey: EssentialWindow.Key) {
        essentialWindows[windowKey]?.let { (window, _) ->
            attachWindow(window)
        } ?: throw IllegalStateException("$windowKey is not a known essential window key")
    }

    /**
     * Remove an essential window
     */
    fun removeEssentialWindow(windowKey: EssentialWindow.Key) {
        val (window, _) = essentialWindows[windowKey]
            ?: throw IllegalStateException("$windowKey is not a known essential window key")
        if (currentWindow === window)
            throw IllegalStateException("$windowKey cannot be removed when it's active")
        // remove from scope
        scope -= window
        // remove from map
        essentialWindows.remove(windowKey)
    }

    /**
     * Attach a new window, removing the old one
     * This function initialize the view for windows and save it for essential windows.
     * [attachWindow] includes the operation done by [addEssentialWindow].
     */
    fun attachWindow(window: InputWindow) {
        if (window === currentWindow) {
            Timber.d("Skip attaching $window")
            return
        }
        closeInkVoice()
        val newView = if (window is EssentialWindow) {
            // keep the view for essential windows
            essentialWindows[window.key]?.second ?: window.onCreateView()
                .also { essentialWindows[window.key] = window to it }
        } else {
            // add the new window to scope, except essential windows (they are always in scope)
            scope += window
            window.onCreateView()
        }
        // Dictation embeds the live keyboard. Covering its root here hides the shared
        // photo after VoiceWindow creates its children, especially without glass.
        val directInput = window is org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow ||
            window is org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow ||
            window is VoiceWindow
        // The more panel manages its own zero-to-full photo backdrop, including theme changes.
        if (window !is org.fcitx.fcitx5.android.input.status.StatusAreaWindow)
            org.fcitx.fcitx5.android.data.theme.GlassSurface.bind(newView, theme, directInput)
        if (currentWindow != null) {
            val oldWindow = currentWindow!!
            val oldView = currentView!!
            // End any outgoing overlay before reattaching a cached keyboard or candidate list.
            TransitionManager.endTransitions(view)
            if (oldWindow.useTransitions && window.useTransitions) prepareAnimation(
                oldWindow.exitAnimation(window),
                window.enterAnimation(oldWindow),
                oldView,
                newView
            )
            // notify the window that it will be detached
            oldWindow.onDetached()
            // remove the old window from layout
            view.removeView(oldView)
            // broadcast the old window was removed from layout
            broadcaster.onWindowDetached(oldWindow)
            Timber.d("Detach $oldWindow")
            // finally remove the old window from scope only if it's not an essential window,
            if (oldWindow !is EssentialWindow)
                scope -= oldWindow
        }
        // call before attached for essential window
        if (window is EssentialWindow)
            window.beforeAttached()
        // add the new window to layout
        view.apply { add(newView, lParams(matchParent, matchParent)) }
        currentView = newView
        Timber.d("Attach $window")
        // notify the window it was attached
        window.onAttached()
        currentWindow = window
        onAdditionalHeightChanged?.invoke()
        // broadcast the new window was added to layout
        broadcaster.onWindowAttached(window)
    }

    override val view: FrameLayout by lazy { context.frameLayout(R.id.input_window) }

    override fun onScopeSetupFinished(scope: DynamicScope) {
        this.scope = scope
    }

    fun isAttached(window: InputWindow) = currentWindow === window
}
