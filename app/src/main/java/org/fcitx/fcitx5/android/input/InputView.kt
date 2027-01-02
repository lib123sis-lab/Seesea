/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.View.GONE
import android.view.View.OnClickListener
import android.view.View.VISIBLE
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import androidx.annotation.RequiresApi
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.KeyboardBackdropView
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcaster
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.broadcast.PunctuationComponent
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.CursorTouchpad
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.picker.emojiPicker
import org.fcitx.fcitx5.android.input.picker.emoticonPicker
import org.fcitx.fcitx5.android.input.picker.symbolPicker
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.withAppLocale
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.withTheme
import splitties.views.dsl.core.wrapContent
import timber.log.Timber

/** REL-3 resync reads one bounded candidate window; the engine total is reported separately. */
private const val PANEL_RESYNC_CANDIDATES = 24

@SuppressLint("ViewConstructor")
class InputView(
    service: FcitxInputMethodService,
    fcitx: FcitxConnection,
    initialTheme: Theme
) : BaseInputView(service, fcitx, initialTheme) {

    private val keyBorder by ThemeManager.prefs.keyBorder

    private val startupMonitor = StartupFrameMonitor(this) { service.inputSessionId }
    internal val startupFrameProbe get() = startupMonitor.startupFrameProbe

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ink.attach(::refreshHeightHandle)
        startupFrameProbe?.let { if (it.attachMs < 0) it.attachMs = android.os.SystemClock.elapsedRealtime() - it.startMs }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val probe = startupFrameProbe
        if (probe == null) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        startupMonitor.measure(probe, widthMeasureSpec, heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val probe = startupFrameProbe
        if (probe == null) {
            super.onLayout(changed, left, top, right, bottom)
            updateCollapsedGeometry(right - left, bottom - top)
            return
        }
        val start = android.os.SystemClock.elapsedRealtimeNanos()
        if (probe.layoutFirstMs < 0) probe.layoutFirstMs = android.os.SystemClock.elapsedRealtime() - probe.startMs
        try { super.onLayout(changed, left, top, right, bottom) } finally {
            probe.layoutUs += (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000L
            probe.layoutCount++
        }
        updateCollapsedGeometry(right - left, bottom - top)
    }

    private val customBackground = KeyboardBackdropView(context)

    private val placeholderOnClickListener = OnClickListener { }

    internal val popup = PopupComponent()
    private val commonKeyActionListener = CommonKeyActionListener()
    internal val controlGestures = org.fcitx.fcitx5.android.input.bar.ControlGestures(
        service, popup, commonKeyActionListener::dispatchBinding, ::flushKeyboardTaps)
    internal val bottomPaddingSpace = org.fcitx.fcitx5.android.input.toolbar.LiftBar(
        service, theme, ::updateKeyboardSize, ::runLiftTool, controlGestures
    ).apply {
        id = View.generateViewId()
        // height as keyboardBottomPadding
        // bottomMargin as WindowInsets (Navigation Bar) offset
        setOnClickListener(placeholderOnClickListener)
    }

    private val scope = DynamicScope()
    // AppCompat only applies the per-app language to activities. The keyboard lives in the input
    // method service, so every component gets its strings from this themed context: override the
    // app locale here so key hints, candidate bar and voice/translation windows match the app
    // language instead of the system one.
    internal val themedContext = context.withAppLocale().withTheme(R.style.Theme_InputViewTheme)
    private val broadcaster = InputBroadcaster()
    private val punctuation = PunctuationComponent()
    private val returnKeyDrawable = ReturnKeyDrawableComponent()
    private val preeditEmptyState = PreeditEmptyStateComponent()
    internal val preedit = PreeditComponent()
    // Visibility callbacks can run synchronously during view construction.
    internal val stripOverlay = org.fcitx.fcitx5.android.input.preedit.StripTapPopup(this) { x, y ->
        beforeExternalKey()
        preedit.ui.handleTap(x, y)
    }

    private val modes = InputModeController()
    internal val windowManager = InputWindowManager()
    internal val kawaiiBar = KawaiiBarComponent(controlGestures)
    internal fun dismissCandidateTools(): Boolean = kawaiiBar.hideCandidateToolbar()
    internal fun beforeExternalKey() {
        controlGestures.beforeExternalKey()
        dismissCandidateTools()
    }
    private fun runLiftTool(id: String) = kawaiiBar.runLiftTool(id)
    private fun flushKeyboardTaps() { keyboardWindow.activeKeyboard?.flushPendingTaps() }
    private val horizontalCandidate = HorizontalCandidateComponent()
    internal val keyboardWindow = KeyboardWindow()
    private var boundKeys = KeyBindings.load(context)

    internal fun refreshLetterBindings(): Boolean {
        if (isDisposed) return false
        val next = KeyBindings.load(context)
        val changed = LetterBindingRefresh.changedKeys(boundKeys, next) ?: return false
        if (!keyboardWindow.refreshLetterBindings(changed)) return false
        boundKeys = next
        return true
    }

    private val symbolPicker = symbolPicker()
    private val emojiPicker = emojiPicker()
    private val emoticonPicker = emoticonPicker()

    /**
     * REL-3: when a broadcast receiver falls behind we re-read the cached panel and a bounded
     * candidate window once, instead of leaving stale candidate state until the next engine event.
     */
    private var panelResyncScheduled = false
    private var nativePresentationRevision = 0L

    init {
        broadcaster.onSequenceGap = { _, _ -> schedulePanelResync() }
    }

    private fun schedulePanelResync() {
        if (panelResyncScheduled) return
        panelResyncScheduled = true
        post {
            panelResyncScheduled = false
            val session = service.inputSessionId
            val connection = service.currentInputConnection ?: return@post
            val revision = nativePresentationRevision
            service.postFcitxJob {
                val panel = inputPanelCached
                val client = clientPreeditCached
                val values = getCandidates(0, PANEL_RESYNC_CANDIDATES)
                post applySnapshot@{
                    if (!isAttachedToWindow || !handleEvents || session != service.inputSessionId ||
                        connection !== service.currentInputConnection || revision != nativePresentationRevision
                    ) return@applySnapshot
                    val visible = strip.stripPanel(panel)
                    // Recover both halves of the same snapshot after a missed event.
                    preeditEmptyState.updatePreeditEmptyState(
                        client.takeUnless { PreeditLifecycle.refusesPreedit(it.toString()) } ?: FormattedText.Empty,
                        visible.preedit.takeUnless { PreeditLifecycle.refusesPreedit(it.toString()) } ?: FormattedText.Empty
                    )
                    broadcaster.onInputPanelUpdate(visible)
                    broadcaster.onCandidateUpdate(FcitxEvent.CandidateListEvent.Data(values.size, values))
                }
            }
        }
    }

    private fun setupScope() {
        scope += this@InputView.wrapToUniqueComponent()
        scope += service.wrapToUniqueComponent()
        scope += fcitx.wrapToUniqueComponent()
        scope += theme.wrapToUniqueComponent()
        scope += themedContext.wrapToUniqueComponent()
        scope += broadcaster
        scope += popup
        scope += punctuation
        scope += returnKeyDrawable
        scope += preeditEmptyState
        scope += preedit
        scope += commonKeyActionListener
        scope += modes
        scope += windowManager
        scope += kawaiiBar
        scope += horizontalCandidate
        broadcaster.onScopeSetupFinished(scope)
    }

    internal val keyboardPrefs = AppPrefs.getInstance().keyboard

    private val focusChangeResetKeyboard by keyboardPrefs.focusChangeResetKeyboard

    internal val strip: KeyboardStrip = KeyboardStrip(this)
    internal val viewport: KeyboardViewport = KeyboardViewport(this)
    private val keyboardHeightDragHandle get() = viewport.keyboardHeightDragHandle
    private fun refreshHeightHandle() = viewport.refreshHeightHandle()
    private fun updateKeyboardSize() = viewport.updateKeyboardSize()

    internal fun applyKeyboardMode(mode: CompactKeyboard.Mode, side: CompactKeyboard.Side) =
        viewport.applyKeyboardMode(mode, side)
    internal fun applyFloatingSizeLock(locked: Boolean) = viewport.applyFloatingSizeLock(locked)
    internal val touchSlopPx = android.view.ViewConfiguration.get(context).scaledTouchSlop

    private val ink = KeyboardInkController(
        this, keyboardWindow, windowManager, preeditEmptyState, kawaiiBar, popup,
        keyboardHeightDragHandle, touchSlopPx
    ) { super.dispatchTouchEvent(it) }

    private var consumedToolPress = false

    private fun hitHeightEdge(event: MotionEvent): Boolean {
        if (!keyboardViewReady || viewport.oneHand || viewport.tabletSmallKeyboard || !windowManager.isMainKeyboard ||
            ink.isOpen || event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS
        ) return false
        val bar = kawaiiBar.view
        // A translation pill above the candidate row owns its entire surface.
        val offset = if (bar.visibility == VISIBLE)
            (bar.height - dp(KawaiiBarComponent.HEIGHT)).coerceAtLeast(0) else 0
        val y = event.y - keyboardView.y - offset
        val guard = dp(KeyboardHeightDragHandle.EDGE_GUARD_DP)
        if (y < 0f || y >= dp(KeyboardHeightDragPolicy.TOUCH_HEIGHT_DP) ||
            event.x < guard || event.x >= width - guard) return false
        return true
    }

    internal val heightGesture = HeightEdgeGesture(
        this, keyboardHeightDragHandle, touchSlopPx, { windowManager.isMainKeyboard }, ::hitHeightEdge
    ) { cancel ->
        super.dispatchTouchEvent(cancel)
        ink.reset()
        viewport.cancelPreeditTap()
        popup.dismissAll()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN)
            consumedToolPress = kawaiiBar.beforeControlDown(event)
        if (consumedToolPress) {
            ink.reset()
            return true
        }
        if (heightGesture.dispatch(event)) return true
        viewport.prepareDispatch(event)
        ink.observe(event, viewport.resizePending || heightGesture.waiting)
        val down = event.actionMasked == MotionEvent.ACTION_DOWN
        if (down) ink.onDown(event)
        val handled = super.dispatchTouchEvent(event)
        // A video theme may pause its player synchronously. Dispatch the key and
        // its haptic before notifying the background of the tap.
        if (down) customBackground.noteTap()
        // Follow only the cursor gesture accepted during dispatch, not long presses on other keys.
        loupe.drive(event, viewport.resizing)
        // A long-press popup (grid or menu) is torn down by the key's Up/Cancel gesture. If that
        // gesture never reaches the key — a second finger, an intercepted move or a window swap —
        // the popup stays on screen after the finger is lifted. Clean it up on every final event.
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            popup.dismissAll()
        }
        return handled || heightGesture.waiting
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        viewport.onInterceptTouchEvent(event) || super.onInterceptTouchEvent(event)

    override fun onTouchEvent(event: MotionEvent): Boolean =
        viewport.onTouchEvent(event) || super.onTouchEvent(event)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        viewport.onConfigurationChanged(newConfig)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewport.onSizeChanged(w, h, oldw, oldh)
    }

    internal fun refreshStripPreedit() = strip.applyStripPreeditLayout()
    internal fun stripTouchableRegion() = strip.stripTouchableRegion()
    internal fun floatingTouchableRegion() = strip.floatingTouchableRegion()
    internal val deck = KeyboardDeck(
        this, themedContext, customBackground, kawaiiBar, windowManager, preedit,
        keyboardHeightDragHandle, bottomPaddingSpace, startupMonitor
    )
    internal val translationSlot get() = deck.translationSlot
    internal val translationRail get() = deck.translationRail

    internal val translationSpeakers get() = kawaiiBar.translationSpeakers

    internal fun startTranslationVoice() = kawaiiBar.showVoicePanel()

    internal fun resizeTranslation() {
        val active = translationSlot.visibility == View.VISIBLE
        translationRail.visibility = if (active) View.VISIBLE else View.GONE
        kawaiiBar.setTranslating(active)
        if (keyboardViewReady) {
            strip.applyStripPreeditLayout()
            updateKeyboardSize()
        }
    }

    internal fun clearTranslationKeys() {
        (keyboardWindow.activeKeyboard as? NineKeySentenceKeyboard)?.clearLocalSessionOnSwitch("translation")
        org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates.clear()
    }

    val keyboardView: View

    /** False until [keyboardView] is assigned in init; early strip layout must not touch it. */
    internal var keyboardViewReady = false
        private set

    internal val cursorTouchpad by lazy {
        CursorTouchpad(
            keyboardView, service, dp(12).toFloat(),
            kawaiiBar.view.height + dp(2).toFloat(),
            excludedView = keyboardHeightDragHandle,
            excludedLift = bottomPaddingSpace.grip,
            nativeComposition = { preedit.nativeCompositionForCursor }
        )
    }

    internal val loupe = CursorLoupe(this, preedit, { cursorTouchpad }, dp(120), dp(12).toFloat())
    private val cursorMagnifier get() = loupe.view
    private val magnifierDiameterPx get() = loupe.diameter

    /** r19: 九键本地会话不经过引擎，切走时要能找到实例做收尾。 */
    private var nineKeyKeyboardRef: NineKeySentenceKeyboard? = null

    init {
        // MUST call before any operation
        setupScope()
        // 纠正建议会从后台协程（输入事件的 Worker 线程）回调；直接在回调里改 TextView
        // 会抛 CalledFromWrongThreadException 让输入法进程崩溃（大写字母 + 输出键可复现），
        // 因此统一切回主线程再更新候选栏。
        org.fcitx.fcitx5.android.data.theme.GlassSurface.bind(kawaiiBar.glassSurface, theme)

        // restore punctuation mapping in case of InputView recreation
        fcitx.launchOnReady {
            org.fcitx.fcitx5.android.input.candidates.NineKeyScript.update(it.statusAreaActionsCached)
            punctuation.updatePunctuationMapping(it.statusAreaActionsCached)
        }

        // make sure KeyboardWindow's view has been created before it receives any broadcast
        windowManager.addEssentialWindow(keyboardWindow, createView = true)
        keyboardWindow.dismissHandwritingOverlay = { ink.close() }
        // 用户反馈 ②：26/9 键切换后立即重算独立 preedit 条（九键下折叠）。
        nineKeyKeyboardRef = keyboardWindow.activeKeyboard as? NineKeySentenceKeyboard
        keyboardWindow.onActiveKeyboardChanged = {
            val previous = nineKeyKeyboardRef
            nineKeyKeyboardRef = keyboardWindow.activeKeyboard as? NineKeySentenceKeyboard
            if (previous != null && nineKeyKeyboardRef == null) clearNineKeySessionOnLayoutSwitch(previous)
            refreshStripPreedit()
        }
        modes.closeHandwritingOnKeyboard = { ink.close() }
        modes.suspendInk = {
            (windowManager.currentInputWindow as? org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow)
                ?.pauseInk()
        }
        windowManager.addEssentialWindow(symbolPicker)
        windowManager.addEssentialWindow(emojiPicker)
        windowManager.addEssentialWindow(emoticonPicker)
        // show KeyboardWindow by default
        windowManager.attachWindow(KeyboardWindow)

        broadcaster.onImeUpdate(fcitx.runImmediately { inputMethodEntryCached })

        var artwork: Theme? = null
        theme.bind(customBackground) { view, palette ->
            val source = if (palette is Theme.Runtime) palette.source else palette
            if (artwork !== source) {
                view.renderBackdrop(palette, keyBorder)
                artwork = source
            } else view.applyGlassOverlay(palette)
        }

        keyboardView = deck.create(viewport.floatingDragHandle)
        keyboardViewReady = true
        strip.applyStripPreeditLayout()

        windowManager.onAdditionalHeightChanged = { updateKeyboardSize() }
        preedit.onPreviewVisibilityChanged = { kawaiiBar.onLiftContentChanged?.invoke() }
        kawaiiBar.onLiftContentChanged = {
            if (bottomPaddingSpace.shortcutsVisible &&
                (kawaiiBar.view.visibility == GONE) != viewport.hideTopBar()) updateKeyboardSize()
        }
        viewport.observeSize()

        add(preedit.ui.root, lParams(matchParent, wrapContent) {
            above(keyboardView)
            centerHorizontally()
        })
        preedit.ui.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            strip.syncStripTapPopup()
        }
        add(keyboardView, lParams(matchParent, wrapContent) {
            centerHorizontally()
            bottomOfParent()
        })
        // G38: fixed-size overlay positioned only by translation, so updateKeyboardSize() — and
        // the remembered keyboard height — stay independent of it. Added below popup.root so the
        // popup still paints on top.
        add(cursorMagnifier, lParams(magnifierDiameterPx, magnifierDiameterPx) {
            topOfParent()
            startOfParent()
        })
        theme.bind(cursorMagnifier) { view, palette ->
            view.updateColors(
                palette.popupBackgroundColor,
                palette.popupTextColor,
                palette.genericActiveBackgroundColor,
            )
        }
        add(popup.root, lParams(matchParent, matchParent) {
            centerVertically()
            centerHorizontally()
        })
        // Above, the first size pass runs before the outer constraints are attached.
        // Apply the optional tablet width after the actual view hierarchy exists.
        updateKeyboardSize()

        viewport.observePlacement()
    }

    override fun applyTheme(palette: Theme) {
        val unchangedPalette = (theme as? Theme.Runtime)?.source == palette
        super.applyTheme(palette)
        if (keyboardViewReady) {
            if (unchangedPalette) bottomPaddingSpace.refresh()
            deck.applyTheme(palette)
            updateKeyboardSize()
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets =
        viewport.onApplyWindowInsets(insets, getNavBarBottomInset(insets))
    /**
     * called when [InputView] is about to show, or restart
     */
    private var characterInputOwner = 0L

    fun startInput(info: EditorInfo, capFlags: CapabilityFlags, restarting: Boolean = false, virtualKeyboard: Boolean = true) {
        ink.reset()
        startupMonitor.arm(info, virtualKeyboard)
        refreshHeightHandle()
        bottomPaddingSpace.refreshHandle()
        loupe.dismiss()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterInputOwner)
        characterInputOwner = org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.openInput()
        ThemeManager.inputSessionActive = true
        customBackground.sessionActive = true
        strip.hostEditorInfo = info
        viewport.updateSearchInset()
        strip.updateStripPlacement()
        // Browser metadata and enabled keyboards can change between startInput and a view rebuild.
        service.refreshLanguagePolicy(info)
        broadcaster.onStartInput(info, capFlags)
        returnKeyDrawable.updateDrawableOnEditorInfo(info)
        if (focusChangeResetKeyboard || !restarting) {
            windowManager.attachWindow(KeyboardWindow)
        }
        modes.startInput(virtualKeyboard)
        viewport.rememberLockedSize()
    }

    fun finishInput() {
        viewport.cancelFloatingGesture()
        ink.reset()
        startupMonitor.clear()
        ink.close()
        loupe.dismiss()
        kawaiiBar.onEditorHidden()
        horizontalCandidate.onEditorHidden()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterInputOwner)
        characterInputOwner = 0L
        strip.hostEditorInfo = null
        ThemeManager.inputSessionActive = false
        customBackground.sessionActive = false
        kawaiiBar.stopSystemBackdrop()
        modes.finishInput()
    }

    private fun refreshScript(actions: Array<org.fcitx.fcitx5.android.core.Action>) {
        if (!org.fcitx.fcitx5.android.input.candidates.NineKeyScript.update(actions)) return
        horizontalCandidate.onScriptChanged()
        ink.onScriptChanged()
        when (val active = windowManager.currentInputWindow) {
            is org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow -> active.onScriptChanged()
            is org.fcitx.fcitx5.android.input.candidates.expanded.window.BaseExpandedCandidateWindow<*> ->
                active.onScriptChanged()
            else -> Unit
        }
    }

    override fun handleFcitxEvent(it: FcitxEvent<*>) {
        when (it) {
            is FcitxEvent.CandidateListEvent -> {
                nativePresentationRevision++
                broadcaster.onCandidateUpdate(it.data)
            }
            is FcitxEvent.ClientPreeditEvent -> {
                nativePresentationRevision++
                // A late echo of a committed composition must not flip the empty-state back to
                // non-empty: that is what re-showed the preedit strip (and the return key) after
                // the word was already on screen. Emptiness is still forwarded, so a real clear
                // can always collapse the strip.
                if (!PreeditLifecycle.refusesPreedit(it.data.toString()))
                    preeditEmptyState.updatePreeditEmptyState(clientPreedit = it.data)
                ink.onEditorStateChanged()
                broadcaster.onClientPreeditUpdate(it.data)
            }
            is FcitxEvent.InputPanelEvent -> {
                nativePresentationRevision++
                // In omnibox / fullscreen-extract hosts the strip must show the remaining pinyin
                // only: auxiliary text repeats characters the field already committed.
                val panel = strip.stripPanel(it.data)
                if (!PreeditLifecycle.refusesPreedit(panel.preedit.toString()))
                    preeditEmptyState.updatePreeditEmptyState(preedit = panel.preedit)
                ink.onEditorStateChanged()
                broadcaster.onInputPanelUpdate(panel)
                loupe.refreshIfVisible()
            }
            is FcitxEvent.IMChangeEvent -> {
                broadcaster.onImeUpdate(it.data)
            }
            is FcitxEvent.StatusAreaEvent -> {
                refreshScript(it.data.actions)
                punctuation.updatePunctuationMapping(it.data.actions)
                broadcaster.onStatusAreaUpdate(it.data.actions)
            }
            else -> {}
        }
    }

    fun updateSelection(start: Int, end: Int) {
        ink.onEditorStateChanged()
        broadcaster.onSelectionUpdate(start, end)
    }

    internal fun onHostCommit() = horizontalCandidate.onHostCommit()

    internal val fullPinyinActive get() = !isDisposed && modes.fullPinyinActive
    internal fun pendingModeSpelling(): String = if (isDisposed) "" else preedit.pendingSpelling

    /** Retire the old strip without sending a key or committing the draft to the editor. */
    internal fun clearModeSpelling() {
        if (isDisposed) return
        preedit.clearPendingKeys()
        // A fast switch can precede the first native panel. Its preview still needs an empty event.
        if (preeditEmptyState.isEmpty) {
            broadcaster.onPreeditEmptyStateUpdate(true)
        } else {
            preeditEmptyState.updatePreeditEmptyState(FormattedText.Empty, FormattedText.Empty)
        }
        clearModeCandidates()
    }

    internal fun refreshEmojiSuggestion() = kawaiiBar.refreshEmojiSuggestion()

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        return kawaiiBar.handleInlineSuggestions(response)
    }

    /** 用户反馈 r19：九键本地会话不经过引擎，切到 26 键时必须手动收尾（条带/候选/浮层）。 */
    private fun clearNineKeySessionOnLayoutSwitch(previous: NineKeySentenceKeyboard) {
        previous.clearLocalSessionOnSwitch(keyboardWindow.currentLayoutName)
        clearModeCandidates()
    }

    private fun clearModeCandidates() {
        stripOverlay.dismiss()
        // 候选条持有的是本地 pushed texts，不随引擎清空而刷新，这里直接清一次。
        horizontalCandidate.adapter.updateCandidates(emptyArray(), 0, IntArray(0))
    }

    var isDisposed = false
        private set

    /**
     * §12①：IME 窗口隐藏时把候选的所有浮层一起收掉。候选条本体在 IME 窗口里，跟着窗口一起
     * 隐藏，但 stripTapPopup这类 PopupWindow 用的是宿主 token，会留在屏幕上吞触摸。
     */
    fun hideCandidateSurfaces(reason: String) {
        stripOverlay.dismiss()
        Timber.d(
            "candidate window hidden reason=%s barAttached=%b barVisibility=%d",
            reason, kawaiiBar.view.isAttachedToWindow, kawaiiBar.view.visibility
        )
    }

    fun restoreCandidateSurfaces(reason: String) {
        Timber.d("candidate window restored reason=%s", reason)
        post { if (!isDisposed) updateKeyboardSize() }
    }

    /** 键盘视图塌成 0 高时系统仍认为 IME 显示中，四个生命周期回调都不来；这里按几何判断。 */
    private var collapsedGeometry = false
    private val collapsedGeometryCheck = Runnable {
        if (isDisposed) return@Runnable
        val collapsed = width == 0 || height < dp(24)
        if (!collapsed) return@Runnable
        hideCandidateSurfaces("collapsed-geometry")
        service.hideNumberedCandidatesView("collapsed-geometry")
        Timber.d("candidate surfaces hidden hook=collapsed-geometry h=%d", height)
    }

    private fun updateCollapsedGeometry(w: Int, h: Int) {
        val collapsed = w == 0 || h < dp(24)
        if (collapsed == collapsedGeometry) return
        collapsedGeometry = collapsed
        removeCallbacks(collapsedGeometryCheck)
        if (collapsed) postDelayed(collapsedGeometryCheck, 200)
        else restoreCandidateSurfaces("expanded-geometry")
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE && keyboardViewReady) {
            refreshHeightHandle()
            bottomPaddingSpace.refreshHandle()
            viewport.rememberLockedSize()
        }
        if (visibility != View.VISIBLE) hideCandidateSurfaces("window-visibility-gone")
        // IME 窗口隐藏时浮层必须一起收起，不能留在屏幕上拦截触摸。
        if (visibility != View.VISIBLE) stripOverlay.dismiss()
    }

    override fun onDetachedFromWindow() {
        ink.detach()
        hideCandidateSurfaces("detached")
        stripOverlay.dismiss()
        startupMonitor.clear()
        ink.close()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterInputOwner)
        characterInputOwner = 0L
        viewport.cancelOnDetach()
        isDisposed = true
        ThemeManager.inputSessionActive = false
        customBackground.sessionActive = false
        kawaiiBar.stopSystemBackdrop()
        viewport.stopObserving()
        modes.finishInput()
        // clear DynamicScope, implies that InputView should not be attached again after detached.
        scope.clear()
        super.onDetachedFromWindow()
    }
}
