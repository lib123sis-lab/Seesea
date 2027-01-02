/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService.Insets
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.core.view.doOnLayout
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboardSession
import org.fcitx.fcitx5.android.input.adaptive.FloatingAutoWindow
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.utils.keyboardLocaleTag
import org.fcitx.fcitx5.android.utils.monitorCursorAnchor
import org.fcitx.fcitx5.android.utils.styledFloat
import timber.log.Timber

/** The view pair, preferences and physical-candidate geometry for one IME window. */
internal class ImeWindow(
    private val service: FcitxInputMethodService,
    private val endTranslation: () -> Unit,
    private val reevaluateSession: () -> Unit,
) {
    private val window get() = service.window
    private val resources get() = service.resources
    private val editorSession get() = service.inputSessionId
    private val currentInputConnection get() = service.currentInputConnection
    private val currentInputEditorInfo get() = service.currentInputEditorInfo
    private val editorActive get() = service.editorActive
    private val serviceDestroyed get() = service.serviceDestroyed
    private val isInputViewShown get() = service.isInputViewShown
    private val prefs = AppPrefs.getInstance()
    private lateinit var fcitx: FcitxConnection
    var capabilityFlags = CapabilityFlags.DefaultFlags

    private lateinit var decorView: View
    private lateinit var contentView: FrameLayout
    var inputView: InputView? = null
        private set
    var candidatesView: CandidatesView? = null
        private set

    private val navbarMgr = NavigationBarManager()
    val inputDeviceMgr: InputDeviceManager = InputDeviceManager onChange@{
        configureInputWindow()
        val w = window.window ?: return@onChange
        navbarMgr.evaluate(w, useVirtualKeyboard = it)
        reevaluateSession()
    }

    fun observeSettings(connection: FcitxConnection) {
        fcitx = connection
        recreateInputViewPrefs.forEach {
            it.registerOnChangeListener(recreateInputViewListener)
        }
        keyCustomPreferences.registerOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingToolbar.registerOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingModes.registerOnSharedPreferenceChangeListener(keyCustomChangeListener)
        prefs.candidates.registerOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.addOnChangedListener(onThemeChangeListener)
    }

    fun attach() {
        decorView = window.window!!.decorView
        contentView = decorView.findViewById(android.R.id.content)
        keyboardSession.finish(CompactKeyboard.mode())
        appsRevision = CompactKeyboard.appsRevision
        sizeRevision = CompactKeyboard.sizeRevision
        keyboardObserver = CompactKeyboard.observe(::onKeyboardPreferencesChanged)
        CompactKeyboard.applySplit(compactKeyboardMode() == CompactKeyboard.Mode.HANDED)
    }

    fun stopObservingKeyboard() {
        keyboardObserver?.invoke()
        keyboardObserver = null
    }

    fun stopObservingSettings() {
        recreateInputViewPrefs.forEach {
            it.unregisterOnChangeListener(recreateInputViewListener)
        }
        keyCustomPreferences.unregisterOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingToolbar.unregisterOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingModes.unregisterOnSharedPreferenceChangeListener(keyCustomChangeListener)
        keyRefreshHandler.removeCallbacks(refreshBoundKeys)
        prefs.candidates.unregisterOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.removeOnChangedListener(onThemeChangeListener)
    }

    private val recreateInputViewPrefs: Array<ManagedPreference<*>> = arrayOf(
        prefs.keyboard.showNumberRow,
        prefs.keyboard.expandKeypressArea,
        prefs.advanced.disableAnimation,
        prefs.advanced.ignoreSystemWindowInsets,
    )

    val layoutLifecycle = KeyboardLayoutLifecycle()

    private fun canReuseCurrentViews() = layoutLifecycle.canReuse(
        alive = inputView?.isDisposed == false,
        attached = inputView?.parent != null,
        candidatesAttached = candidatesView?.parent != null,
        style = ThemeManager.styleRevision,
        tag = service.keyboardLocaleTag(),
    )

    private fun replaceInputView(theme: Theme): InputView {
        endTranslation()
        val newInputView = InputView(service, fcitx, theme)
        // 新视图 = 新一代布局，阶段从 VIEW_READY 起算，挂好之后才推进到 THEME_APPLIED。
        layoutLifecycle.begin()
        service.setInputView(newInputView)
        inputDeviceMgr.setInputView(newInputView)
        navbarMgr.setupInputView(newInputView)
        inputView = newInputView
        layoutLifecycle.applied(ThemeManager.styleRevision, service.keyboardLocaleTag())
        return newInputView
    }

    private fun replaceCandidateView(theme: Theme): CandidatesView {
        val newCandidatesView = CandidatesView(service, fcitx, theme)
        // replace CandidatesView manually
        contentView.removeView(candidatesView)
        // put CandidatesView directly under content view
        contentView.addView(newCandidatesView)
        inputDeviceMgr.setCandidatesView(newCandidatesView)
        navbarMgr.setupInputView(newCandidatesView)
        candidatesView = newCandidatesView
        return newCandidatesView
    }

    private fun replaceInputViews(theme: Theme) {
        navbarMgr.evaluate(window.window!!)
        replaceInputView(theme)
        replaceCandidateView(theme)
    }

    // A live style/key change doesn't get another framework onStartInputView callback.
    // Let the new mode controller join this editor before accepting toolbar taps.
    fun rebuildForSettings(theme: Theme, candidates: Boolean = false) {
        val session = editorSession
        val connection = currentInputConnection
        val resume = editorActive && isInputViewShown && connection != null
        if (candidates) replaceInputViews(theme) else replaceInputView(theme)
        if (resume && editorActive && session == editorSession && connection === currentInputConnection) {
            currentInputEditorInfo?.let {
                inputView?.startInput(it, capabilityFlags, restarting = true, virtualKeyboard = inputDeviceMgr.isVirtualKeyboard)
            }
        }
    }

    @Keep
    private val recreateInputViewListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        rebuildForSettings(ThemeManager.activeTheme)
    }

    private val keyCustomPreferences by lazy { KeyCustomStore.preferences(service) }
    private val bindingToolbar by lazy { org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences.preferences(service) }
    private val bindingModes by lazy {
        service.getSharedPreferences(org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.PREFS, Context.MODE_PRIVATE)
    }
    // A toolbar move updates two orders and sometimes the hidden set in one edit. Rebuild once
    // after all listeners ran, never in the middle of a button callback or a restore transaction.
    private val keyRefreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var requireFullKeyRefresh = false
    private val refreshBoundKeys = Runnable {
        val full = requireFullKeyRefresh
        requireFullKeyRefresh = false
        val current = inputView
        if (current != null && (full || !current.refreshLetterBindings())) {
            rebuildForSettings(ThemeManager.activeTheme)
        }
    }

    private fun scheduleKeyRefresh(full: Boolean) {
        // Structural changes stay pending across a coalesced restore.
        if (full) requireFullKeyRefresh = true
        keyRefreshHandler.removeCallbacks(refreshBoundKeys)
        keyRefreshHandler.post(refreshBoundKeys)
    }

    private val keyCustomChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        val affected = when (prefs) {
            keyCustomPreferences -> KeyCustomStore.requiresNewKeys(key)
            bindingModes -> if (key == null || key == KeyboardModeStore.KEY_ENABLED) {
                val previous = service.languagePolicy
                val enabled = service.keyboardModes.snapshot().enabledIds
                val changed = previous.englishEnabled != (KeyboardMode.English.id in enabled) ||
                    previous.selected.id !in enabled
                if (changed) service.refreshLanguagePolicy(currentInputEditorInfo)
                changed || KeyBindings.hasTools(service)
            } else false
            else -> when (key) {
                null, "lift-left", "lift-right", "ink-center" -> true
                "hidden", "order", "grid-order" -> KeyBindings.hasTools(service)
                else -> false
            }
        }
        if (affected && inputView != null) {
            // Saving a key can also write default lift shortcuts. KeyBindings.load includes
            // these, so a real change to one of them is detected as a non-letter edit.
            val bindingEdit = when (prefs) {
                keyCustomPreferences -> key == KeyBindings.ENTRIES
                bindingToolbar -> key == "lift-left" || key == "lift-right" || key == "ink-center"
                else -> false
            }
            scheduleKeyRefresh(full = !bindingEdit)
        }
    }

    @Keep
    private val recreateCandidatesViewListener = ManagedPreferenceProvider.OnChangeListener {
        replaceCandidateView(ThemeManager.activeTheme)
    }

    private var themeStyleRevision = ThemeManager.styleRevision

    // The theme a view was built with. Runtime bindings update in place, but a few
    // views (e.g. NavigationBarManager, expanded candidate layout) read palette
    // colors once at creation, so a palette change rebuilds the current IME views.

    @Keep
    private val onThemeChangeListener = ThemeManager.OnThemeChangeListener { theme ->
        if (inputView != null) {
            if (themeStyleRevision != ThemeManager.styleRevision) {
                themeStyleRevision = ThemeManager.styleRevision
                rebuildForSettings(theme, candidates = true)
            } else {
                inputView?.applyTheme(theme)
                candidatesView?.applyTheme(theme)
            }
            updateNavigationBar()
        }
    }

    fun ensureLiveInputView() {
        // AppCompat on older devices can change the UI language without an IME config event.
        if (!layoutLifecycle.matchesLocale(service.keyboardLocaleTag())) {
            replaceInputViews(ThemeManager.activeTheme)
            return
        }
        if (inputView == null || inputView?.isDisposed == true) {
            replaceInputView(ThemeManager.activeTheme)
            return
        }
        // 视图还活着：阶段化之前这里本来就不重建，记一行说明按阶段复用了现有视图。
        val phase = layoutLifecycle.phase
        Timber.d("layout.phase skip=$phase->$phase reason=ensureLiveInputView:live")
    }

    fun createViews() {
        // Reuse both attached views, but still refresh the window geometry on every show.
        if (canReuseCurrentViews()) {
            configureInputWindow()
            return
        }
        replaceInputViews(ThemeManager.activeTheme)
    }

    fun updateNavigationBar() {
        navbarMgr.evaluate(window.window!!)
        navbarMgr.update(window.window!!)
    }

    private fun useCompactTabletWindow(): Boolean =
        resources.configuration.smallestScreenWidthDp >= 600

    val keyboardSession = CompactKeyboardSession()
    private var appsRevision = 0
    private var sizeRevision = 0
    private var layoutRevision = CompactKeyboard.layoutRevision
    private var keyboardObserver: (() -> Unit)? = null
    internal fun compactKeyboardMode() = keyboardSession.mode
    fun tabletSmallKeyboardMode(): Boolean = compactKeyboardMode() == CompactKeyboard.Mode.FLOATING

    private fun autoFloat(host: String?) =
        CompactKeyboard.autoFloat(host, FloatingAutoWindow.isWindowedHost(service))

    fun startKeyboardSession(host: String?, restarting: Boolean) {
        keyboardSession.start(host, restarting, CompactKeyboard.mode(), autoFloat(host))
        CompactKeyboard.applySplit(compactKeyboardMode() == CompactKeyboard.Mode.HANDED)
    }

    private fun onKeyboardPreferencesChanged() {
        if (serviceDestroyed) return
        if (sizeRevision != CompactKeyboard.sizeRevision) {
            sizeRevision = CompactKeyboard.sizeRevision
            inputView?.takeUnless { it.isDisposed }?.applyFloatingSizeLock(CompactKeyboard.sizeLocked())
            return
        }
        val revision = CompactKeyboard.appsRevision
        keyboardSession.preferencesChanged(CompactKeyboard.mode(), revision != appsRevision,
            editorActive && autoFloat(keyboardSession.host))
        appsRevision = revision
        if (layoutRevision != CompactKeyboard.layoutRevision) {
            layoutRevision = CompactKeyboard.layoutRevision
            CompactKeyboard.applySplit(compactKeyboardMode() == CompactKeyboard.Mode.HANDED)
            if (inputView != null) scheduleKeyRefresh(full = true)
            return
        }
        applyKeyboardMode()
    }

    internal fun selectCompactKeyboard(mode: CompactKeyboard.Mode) {
        if (!editorActive || serviceDestroyed) return
        if (keyboardSession.selectForEditor(mode)) applyKeyboardMode()
        else CompactKeyboard.select(mode)
    }

    fun applyKeyboardMode(starting: Boolean = false) {
        val mode = compactKeyboardMode()
        CompactKeyboard.applySplit(mode == CompactKeyboard.Mode.HANDED)
        val changed = inputView?.takeUnless { it.isDisposed }?.applyKeyboardMode(mode, CompactKeyboard.side()) == true
        if (starting || changed) configureInputWindow()
    }

    private fun inputWindowHeight(): Int {
        return if (useCompactTabletWindow() && inputDeviceMgr.isVirtualKeyboard && !tabletSmallKeyboardMode()) ViewGroup.LayoutParams.WRAP_CONTENT
        else ViewGroup.LayoutParams.MATCH_PARENT
    }

    fun configureInputWindow(view: View? = inputView) {
        val height = inputWindowHeight()
        window.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height)
        val rootParams = view?.layoutParams
        val updateRoot = rootParams != null && rootParams.height != height
        if (view != null && rootParams != null && updateRoot) {
            rootParams.height = height
            view.layoutParams = rootParams
        }
        decorLocationUpdated = false
        if (::contentView.isInitialized) {
            val inputArea = contentView.findViewById<FrameLayout>(android.R.id.inputArea)
            val areaParams = inputArea.layoutParams
            val updateArea = areaParams != null && areaParams.height != height
            if (areaParams != null && updateArea) {
                areaParams.height = height
                inputArea.layoutParams = areaParams
            }
            if (BuildConfig.DEBUG && currentInputEditorInfo?.packageName == "org.fcitx.v058fixture") {
                FixtureTimingTrace.log("G61Probe", "configureInputWindow rootUpdated=$updateRoot areaUpdated=$updateArea targetHeight=$height")
            }
            contentView.doOnLayout {
                if (!inputDeviceMgr.isVirtualKeyboard && editorActive) {
                    refreshPhysicalCandidateAnchor()
                }
            }
        }
    }

    private var physicalAnchorRefreshPending = false

    private fun refreshPhysicalCandidateAnchor() {
        if (physicalAnchorRefreshPending) return
        physicalAnchorRefreshPending = true
        val session = editorSession
        val connection = currentInputConnection
        contentView.doOnLayout {
            physicalAnchorRefreshPending = false
            if (session == editorSession && connection === currentInputConnection &&
                !inputDeviceMgr.isVirtualKeyboard && editorActive
            ) {
                updateDecorLocation()
                val anchor = lastCursorAnchorInfo
                if (anchor != null) onUpdateCursorAnchorInfo(anchor)
                else workaroundNullCursorAnchorInfo()
                currentInputConnection?.monitorCursorAnchor()
            }
        }
    }

    fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        // Physical-keyboard candidates need a full coordinate canvas, not a visible soft keyboard.
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, inputWindowHeight())
    }

    private val insets = ImeInsets()

    fun onComputeInsets(outInsets: Insets) {
        val virtual = inputDeviceMgr.isVirtualKeyboard
        insets.compute(outInsets, inputView, decorView, virtual, tabletSmallKeyboardMode())
    }

    fun seedPhysicalAnchor() {
        // Seed the overlay at the visible canvas edge even when the editor claims to
        // monitor cursor anchors; some editors never deliver an initial anchor callback.
        if (!decorLocationUpdated) updateDecorLocation()
        val anchor = lastCursorAnchorInfo
        if (anchor != null) onUpdateCursorAnchorInfo(anchor)
        else workaroundNullCursorAnchorInfo()
        currentInputConnection?.monitorCursorAnchor()
        if (contentSize[0] <= 0f || contentSize[1] <= 0f) {
            refreshPhysicalCandidateAnchor()
        }
    }

    private val contentSize = floatArrayOf(0f, 0f)
    private val decorLocation = floatArrayOf(0f, 0f)
    private val decorLocationInt = intArrayOf(0, 0)
    private var decorLocationUpdated = false

    fun invalidateGeometry() { decorLocationUpdated = false }

    private fun updateDecorLocation() {
        contentSize[0] = contentView.width.toFloat()
        contentSize[1] = contentView.height.toFloat()
        decorView.getLocationOnScreen(decorLocationInt)
        decorLocation[0] = decorLocationInt[0].toFloat()
        decorLocation[1] = decorLocationInt[1].toFloat()
        // contentSize and decorLocation can be completely wrong,
        // when measuring right after the very first onStartInputView() of an IMS' lifecycle
        if (contentSize[0] > 0 && contentSize[1] > 0) {
            decorLocationUpdated = true
        }
    }

    private var lastCursorAnchorInfo: CursorAnchorInfo? = null

    fun clearAnchor() { lastCursorAnchorInfo = null }

    private val anchorPosition = floatArrayOf(0f, 0f, 0f, 0f)

    /**
     * anchor candidates view to bottom-left corner, only works if [decorLocationUpdated]
     */
    private fun workaroundNullCursorAnchorInfo() {
        anchorPosition[0] = 0f
        anchorPosition[1] = contentSize[1]
        anchorPosition[2] = 0f
        anchorPosition[3] = contentSize[1]
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        lastCursorAnchorInfo = info
        val bounds = if (info.composingTextStart >= 0) info.getCharacterBounds(info.composingTextStart) else null
        if (bounds != null) {
            // anchor to start of composing span instead of insertion mark if available
            val horizontal =
                if (candidatesView?.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.right else bounds.left
            anchorPosition[0] = horizontal
            anchorPosition[1] = bounds.bottom
            anchorPosition[2] = horizontal
            anchorPosition[3] = bounds.top
        } else {
            anchorPosition[0] = info.insertionMarkerHorizontal
            anchorPosition[1] = info.insertionMarkerBottom
            anchorPosition[2] = info.insertionMarkerHorizontal
            anchorPosition[3] = info.insertionMarkerTop
        }
        // avoid calling `decorView.getLocationOnScreen` repeatedly
        if (!decorLocationUpdated) {
            updateDecorLocation()
        }
        if (anchorPosition.any(Float::isNaN)) {
            // anchor candidates view to bottom-left corner in case CursorAnchorInfo is invalid
            workaroundNullCursorAnchorInfo()
            return
        }
        // params of `Matrix.mapPoints` must be [x0, y0, x1, y1]
        info.matrix.mapPoints(anchorPosition)
        val (xOffset, yOffset) = decorLocation
        anchorPosition[0] -= xOffset
        anchorPosition[1] -= yOffset
        anchorPosition[2] -= xOffset
        anchorPosition[3] -= yOffset
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    private var showingDialog: Dialog? = null

    fun dismissDialog() { showingDialog?.dismiss() }

    fun showDialog(dialog: Dialog, onDismiss: (() -> Unit)? = null) {
        showingDialog?.dismiss()
        dialog.window?.also {
            if (dialog is android.app.AlertDialog) {
                org.fcitx.fcitx5.android.ui.common.glassDialogBackground(dialog.context)?.let(it::setBackgroundDrawable)
            }
            it.attributes.apply {
                token = decorView.windowToken
                type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
            }
            it.addFlags(
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            )
            it.setDimAmount(service.styledFloat(android.R.attr.backgroundDimAmount))
        }
        dialog.setOnDismissListener {
            if (showingDialog === dialog) showingDialog = null
            onDismiss?.invoke()
        }
        dialog.show()
        showingDialog = dialog
    }

}
