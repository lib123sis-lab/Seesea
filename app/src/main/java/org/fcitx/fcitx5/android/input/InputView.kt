/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input


import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.View.OnClickListener
import android.view.WindowInsets
import android.view.MotionEvent
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement
import org.fcitx.fcitx5.android.input.adaptive.OneHandLayout
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.view.updateLayoutParams
import androidx.core.view.doOnPreDraw
import kotlin.math.roundToInt
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.KeyboardBackdropView
import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutPreferences
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcaster
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.broadcast.PunctuationComponent
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.CursorTouchpad
import org.fcitx.fcitx5.android.input.keyboard.CandidateBarPlacement
import org.fcitx.fcitx5.android.input.keyboard.KeyGesturePolicy
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy.EdgeIntent
import org.fcitx.fcitx5.android.input.keyboard.KeyboardSizing
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.keyboard.StripPlacementResult
import org.fcitx.fcitx5.android.input.keyboard.StripPreeditLayout
import org.fcitx.fcitx5.android.input.keyboard.StripPreeditText
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.picker.emojiPicker
import org.fcitx.fcitx5.android.input.picker.emoticonPicker
import org.fcitx.fcitx5.android.input.picker.symbolPicker
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.voice.VoiceWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.unset
import org.fcitx.fcitx5.android.utils.withAppLocale
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import timber.log.Timber
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.withTheme
import splitties.views.dsl.core.wrapContent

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
    private val startupFrameProbe get() = startupMonitor.startupFrameProbe

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ink.attach(::refreshHeightHandle)
        startupFrameProbe?.let { if (it.attachMs < 0) it.attachMs = android.os.SystemClock.elapsedRealtime() - it.startMs }
    }

    // A docked tablet IME wraps its content. Its measured height includes the
    // current preedit and must never become the next pass's available height.
    // The framework can measure twice, passing the first result as AT_MOST
    // on the second pass. Use configuration bounds for both passes.
    private val sizingHeight: Int
        get() = KeyboardViewportSizing.viewportHeightPx(
            layoutParams?.height == ViewGroup.LayoutParams.WRAP_CONTENT && !tabletSmallKeyboard,
            height, dp(resources.configuration.screenHeightDp), resources.displayMetrics.heightPixels
        )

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

    private val popup = PopupComponent()
    private val commonKeyActionListener = CommonKeyActionListener()
    private val controlGestures = org.fcitx.fcitx5.android.input.bar.ControlGestures(
        service, popup, commonKeyActionListener::dispatchBinding, ::flushKeyboardTaps)
    private val bottomPaddingSpace = org.fcitx.fcitx5.android.input.toolbar.LiftBar(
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
    private val themedContext = context.withAppLocale().withTheme(R.style.Theme_InputViewTheme)
    private val broadcaster = InputBroadcaster()
    private val punctuation = PunctuationComponent()
    private val returnKeyDrawable = ReturnKeyDrawableComponent()
    private val preeditEmptyState = PreeditEmptyStateComponent()
    private val preedit = PreeditComponent()
    // Visibility callbacks can run synchronously during view construction.
    private val stripOverlay = org.fcitx.fcitx5.android.input.preedit.StripTapPopup(this) { x, y ->
        beforeExternalKey()
        preedit.ui.handleTap(x, y)
    }

    private val modes = InputModeController()
    private val windowManager = InputWindowManager()
    private val kawaiiBar = KawaiiBarComponent(controlGestures)
    internal fun dismissCandidateTools(): Boolean = kawaiiBar.hideCandidateToolbar()
    internal fun beforeExternalKey() {
        controlGestures.beforeExternalKey()
        dismissCandidateTools()
    }
    private fun runLiftTool(id: String) = kawaiiBar.runLiftTool(id)
    private fun flushKeyboardTaps() { keyboardWindow.activeKeyboard?.flushPendingTaps() }
    private val horizontalCandidate = HorizontalCandidateComponent()
    private val keyboardWindow = KeyboardWindow()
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
                    val visible = stripPanel(panel)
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

    private val keyboardPrefs = AppPrefs.getInstance().keyboard

    private val focusChangeResetKeyboard by keyboardPrefs.focusChangeResetKeyboard

    // The height tier lives in the input-tools prefs file so the settings screen can write it
    // without adding a keyboard preference row that would also show up in keyboard backups.
    private val keyboardHeightScalePrefs = InputToolPreferences.preferences(service)

    @Keep
    private val onKeyboardHeightScaleChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == InputToolPreferences.KEYBOARD_HEIGHT_SCALE) updateKeyboardSize()
        }

    // G26: multiplier of the drag in progress, or null when the saved value applies. Holding it in
    // memory is what turns a drag into a single disk write on release instead of one per frame.
    private var liveHeightDragRatio: Float? = null

    // Keys height the multiplier scales, captured by the last size pass. It never includes the
    // multiplier itself, so a gesture scales the configuration and not its own previous result.
    private var lastAdaptiveKeysHeightPx = 0

    // G26: a separate band below the candidate bar, so it cannot intercept candidate taps.
    private val heightHandleKey = KeyRef("bar", "heightHandle")
    private val keyboardHeightDragHandle = KeyboardHeightDragHandle(
        themedContext,
        colorProvider = { theme.candidateTextColor },
        baselineHeightPx = { lastAdaptiveKeysHeightPx },
        currentRatio = { liveHeightDragRatio ?: InputToolPreferences.keyboardHeightDragRatio(service) },
        onRatioChanged = { ratio -> onKeyboardHeightDrag(ratio) },
        onRatioCommitted = { ratio -> onKeyboardHeightDragFinished(ratio) },
        onRatioCancelled = { onKeyboardHeightDragCancelled() }
    ).apply {
        id = View.generateViewId()
        controlGestures.bindHandle(this, heightHandleKey, dp(KeyboardHeightDragHandle.DEADZONE_DP))
    }

    private fun refreshHeightHandle() {
        // Keep the strip's constraints and height in hidden and disabled modes.
        keyboardHeightDragHandle.showPill =
            controlGestures.refreshHandle(keyboardHeightDragHandle, heightHandleKey) == HandleMode.ENABLED
    }

    private val keyboardSizePrefs = with(keyboardPrefs) {
        listOf(keyboardHeightPercent, keyboardHeightPercentLandscape, keyboardSidePadding,
            keyboardSidePaddingLandscape, keyboardBottomPadding, keyboardBottomPaddingLandscape)
    }

    private val deckSizing = KeyboardDeckSizing { dp(it) }

    private fun resolveKeyboardSize(targetWidth: Int): KeyboardViewportSizing.Size {
        val available = if (targetWidth > 0) targetWidth else width.takeIf { it > 0 } ?: keyboardView.width
        val result = KeyboardSizing.resolve(service, available, sizingHeight, tabletSmallKeyboard, liveHeightDragRatio)
        lastAdaptiveKeysHeightPx = result.baselinePx
        return result.size
    }

    /** G26: live height while the strip is dragged. The handle throttles these to one per frame. */
    private fun onKeyboardHeightDrag(ratio: Float) {
        liveHeightDragRatio = ratio
        updateKeyboardSize()
    }

    /** G26: one write per gesture; the next size pass reads the value that was just stored. */
    private fun onKeyboardHeightDragFinished(ratio: Float) {
        InputToolPreferences.setKeyboardHeightDragRatio(service, ratio)
        // §13 M-39：松手即写回 prefs（下次 inflate 由 InputToolPreferences.keyboardHeightDragRatio 读回）。
        liveHeightDragRatio = null
        // Unconditional: a very short drag can end before its first throttled live update, and
        // this pass is what applies the stored height in that case.
        updateKeyboardSize()
        timber.log.Timber.d(
            "height handle writeback h=%d ratio=%.2f",
            keyboardWindow.activeKeyboard?.height ?: 0, ratio
        )
    }

    /** Cancel a gesture without changing the persisted height. */
    private fun onKeyboardHeightDragCancelled() {
        liveHeightDragRatio = null
        updateKeyboardSize()
    }
    private var keyboardMode = service.compactKeyboardMode()
    private var handSide = CompactKeyboard.side()
    private val tabletSmallKeyboard get() = keyboardMode == CompactKeyboard.Mode.FLOATING
    private val oneHand get() = keyboardMode == CompactKeyboard.Mode.ONE_HAND

    internal fun applyKeyboardMode(mode: CompactKeyboard.Mode, side: CompactKeyboard.Side): Boolean {
        if (keyboardMode == mode && (!oneHand || handSide == side)) return false
        val wasFloating = tabletSmallKeyboard
        cancelFloatingGesture()
        floatingDragHandle.isPressed = false
        pendingResizeOrigin = null
        stripOverlay.dismiss()
        popup.dismissAll()
        loupe.dismiss()
        keyboardMode = mode
        handSide = side
        updateKeyboardSize()
        updateStripPlacement()
        // Changing hands only moves the surface; request an insets pass for its new touch area.
        requestLayout()
        return wasFloating != tabletSmallKeyboard
    }

    private var observedKeyboardWidth = -1

    private val floatingPrefs = service.getSharedPreferences(FloatingLayoutProfiles.PREFS, android.content.Context.MODE_PRIVATE)
    private val floatingProfiles = FloatingLayoutPreferences(floatingPrefs)
    private fun floatingScope(configuration: Configuration) = FloatingLayoutProfiles.Scope(
        FloatingLayoutProfiles.Mode.FLOATING,
        when (configuration.orientation) {
            Configuration.ORIENTATION_PORTRAIT -> FloatingLayoutProfiles.Orientation.PORTRAIT
            Configuration.ORIENTATION_LANDSCAPE -> FloatingLayoutProfiles.Orientation.LANDSCAPE
            else -> FloatingLayoutProfiles.Orientation.UNDEFINED
        }
    )
    private var profileScope = floatingScope(resources.configuration)
    private val handPrefix get() = FloatingLayoutProfiles.handPrefix(profileScope.orientation)
    private fun readHandLayout() = OneHandLayout.of(
        floatingPrefs.getFloat(handPrefix + "width", OneHandLayout.DEFAULT),
        floatingPrefs.getFloat(handPrefix + "height", OneHandLayout.DEFAULT)
    )
    private var handLayout = readHandLayout()
    private fun fittedHandLayout() = handLayout.fit(width, dp(280))
    private val initialProfile = floatingProfiles.load(profileScope)
    private var floatingPosition = FloatingKeyboardPlacement.Position(initialProfile.x, initialProfile.y)
    private var floatingWidthDp = initialProfile.widthDp
    private var floatingKeysHeightDp = initialProfile.keysHeightDp
    private var sizeLocked = CompactKeyboard.sizeLocked()
    private var awaitingLockedSize = false

    internal fun applyFloatingSizeLock(locked: Boolean) {
        if (sizeLocked == locked) return
        sizeLocked = locked
        if (!locked || !tabletSmallKeyboard) return
        if (resizing) {
            cancelFloatingGesture()
            updateKeyboardSize()
        }
        resize = null
        rememberLockedSize()
    }

    private fun rememberLockedSize() {
        if (!sizeLocked || !tabletSmallKeyboard || awaitingLockedSize ||
            (floatingWidthDp > 0 && floatingKeysHeightDp > 0)) return
        awaitingLockedSize = true
        doOnPreDraw {
            awaitingLockedSize = false
            if (!sizeLocked || !tabletSmallKeyboard || !isShown || !windowManager.isMainKeyboard ||
                isDisposed || hostEditorInfo == null) return@doOnPreDraw
            val density = resources.displayMetrics.density
            val keys = windowManager.view.height - windowManager.additionalHeightPx
            val saved = floatingSnapshot()
            val measured = FloatingLayoutProfiles.lockMeasuredSize(saved,
                (keyboardView.width / density).roundToInt(), (keys / density).roundToInt())
            if (saved == measured) return@doOnPreDraw
            floatingWidthDp = measured.widthDp
            floatingKeysHeightDp = measured.keysHeightDp
            saveFloatingProfile()
        }
    }
    private fun floatingSnapshot() = FloatingLayoutProfiles.Snapshot(
        floatingPosition.x, floatingPosition.y, floatingWidthDp, floatingKeysHeightDp)

    private fun saveFloatingProfile() = floatingProfiles.save(profileScope, floatingSnapshot())

    private fun loadFloatingProfile(scope: FloatingLayoutProfiles.Scope) {
        profileScope = scope
        restoreFloatingProfile(floatingProfiles.load(scope))
    }

    private fun restoreFloatingProfile(profile: FloatingLayoutProfiles.Snapshot) {
        floatingPosition = FloatingKeyboardPlacement.Position(profile.x, profile.y)
        floatingWidthDp = profile.widthDp
        floatingKeysHeightDp = profile.keysHeightDp
    }

    private var pendingResizeOrigin: FloatingKeyboardPlacement.Point? = null
    private fun floatingWidthPx(): Int {
        val metrics = resources.displayMetrics
        // The IME viewport can be narrower than the physical display in split
        // screen; a saved width must remain within the current input surface.
        val viewportWidth = width.takeIf { it > 0 } ?: metrics.widthPixels
        return if (floatingWidthDp > 0) (floatingWidthDp * metrics.density).toInt()
            .coerceIn(FloatingLayoutProfiles.minimumWidthPx(viewportWidth) { dp(it) }, viewportWidth)
        else KeyboardViewportSizing.compactWidthPx(viewportWidth, metrics.density)
    }

    private var resize: KeyboardResize? = null
    private val resizing get() = resize?.active == true
    private var preeditTapArmed = false
    private var twoFingerDownAt = 0L
    private var twoFingerStartX = 0f
    private var twoFingerStartY = 0f
    private var twoFingerTap = false
    private fun detectResize(event: MotionEvent) {
        resize = null
        if (!oneHand && (!tabletSmallKeyboard || sizeLocked)) return
        val x = event.x - keyboardView.x
        val y = event.y - keyboardView.y
        val w = (keyboardView.width * keyboardView.scaleX).roundToInt()
        val h = (keyboardView.height * keyboardView.scaleY).roundToInt()
        if (w <= 0 || h <= 0) return
        // A docked board has no floating rail. Keep the center lift grip free.
        val rect = if (oneHand) {
            val rail = h - minOf(dp(16), h / 8)
            FloatingKeyboardPlacement.Rect(w * .3f, rail.toFloat(), w * .7f, h.toFloat())
        } else floatingDragHandle.let { handle ->
            FloatingKeyboardPlacement.Rect(handle.x, handle.y, handle.x + handle.width, handle.y + handle.height)
        }
        val edges = FloatingKeyboardPlacement.resizeEdges(
            x, y, w, h, rect, if (oneHand) dp(6) else dp(9), if (oneHand) dp(12) else dp(28)
        )
        if (edges == 0) return
        resize = if (oneHand) {
            KeyboardResize.OneHand(edges, event.rawX, event.rawY, fittedHandLayout(), keyboardView.height)
        } else {
            val bounds = FloatingKeyboardPlacement.Rect(keyboardView.x, keyboardView.y,
                keyboardView.x + keyboardView.width, keyboardView.y + keyboardView.height)
            KeyboardResize.Floating(edges, event.rawX, event.rawY, floatingSnapshot(), bounds)
        }
    }

    private fun beginResize(event: MotionEvent): Boolean {
        val gesture = resize ?: return false
        if (event.actionMasked != MotionEvent.ACTION_MOVE ||
            !gesture.begin(event.rawX, event.rawY, event.pointerCount, touchSlopPx)) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    private val touchSlopPx = android.view.ViewConfiguration.get(context).scaledTouchSlop

    private val ink = KeyboardInkController(
        this, keyboardWindow, windowManager, preeditEmptyState, kawaiiBar, popup,
        keyboardHeightDragHandle, bottomPaddingSpace, touchSlopPx
    ) { super.dispatchTouchEvent(it) }

    private var consumedToolPress = false

    private var heightEdge = EdgeIntent.PASS
    private var heightEdgeX = 0f
    private var heightEdgeY = 0f

    private fun cancelHeightEdge() {
        val active = heightEdge == EdgeIntent.RESIZE
        heightEdge = EdgeIntent.PASS
        if (active) {
            parent?.requestDisallowInterceptTouchEvent(false)
            keyboardHeightDragHandle.cancelDrag()
        }
    }

    // Toolbar controls can disallow parent interception on DOWN. Observe their stream
    // here and cancel the child only after a clear vertical drag wins.
    private fun dispatchHeightEdge(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            cancelHeightEdge()
            if (!keyboardViewReady || oneHand || tabletSmallKeyboard || !windowManager.isMainKeyboard ||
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
            heightEdge = EdgeIntent.WAIT
            heightEdgeX = event.rawX
            heightEdgeY = event.rawY
            return false
        }
        if (heightEdge == EdgeIntent.PASS) return false
        if (action == MotionEvent.ACTION_CANCEL || event.pointerCount != 1 || !windowManager.isMainKeyboard) {
            val active = heightEdge == EdgeIntent.RESIZE
            cancelHeightEdge()
            return active
        }
        if (heightEdge == EdgeIntent.WAIT) {
            if (action != MotionEvent.ACTION_MOVE) {
                heightEdge = EdgeIntent.PASS
                return false
            }
            val dy = event.rawY - heightEdgeY
            heightEdge = KeyboardHeightDragPolicy.edgeIntent(event.rawX - heightEdgeX, dy, touchSlopPx,
                event.eventTime - event.downTime, KeyGesturePolicy.LONG_PRESS_MS)
            if (heightEdge != EdgeIntent.RESIZE) return false
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            ink.reset()
            preeditTapArmed = false
            popup.dismissAll()
            parent?.requestDisallowInterceptTouchEvent(true)
            keyboardHeightDragHandle.beginDrag(heightEdgeY + if (dy < 0f) -touchSlopPx else touchSlopPx)
        }
        if (action == MotionEvent.ACTION_UP) {
            heightEdge = EdgeIntent.PASS
            parent?.requestDisallowInterceptTouchEvent(false)
            keyboardHeightDragHandle.dragTo(event.rawY, commit = true)
        } else if (action == MotionEvent.ACTION_MOVE) {
            keyboardHeightDragHandle.dragTo(event.rawY)
        }
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN)
            consumedToolPress = kawaiiBar.beforeControlDown(event)
        if (consumedToolPress) {
            ink.reset()
            return true
        }
        if (dispatchHeightEdge(event)) return true
        // An edge key can disallow interception on DOWN. Only reclaim a real resize
        // drag, then let ViewGroup cancel the key. Middle-grip drags and taps stay intact.
        val pending = resize as? KeyboardResize.Floating
        if (pending != null && !pending.active) {
            if (event.pointerCount > 1) resize = null
            else if (event.actionMasked == MotionEvent.ACTION_MOVE &&
                pending.crossesSlop(event.rawX, event.rawY, touchSlopPx)) {
                requestDisallowInterceptTouchEvent(false)
            }
        }
        ink.observe(event, resize != null || heightEdge == EdgeIntent.WAIT)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            customBackground.noteTap()
            ink.onDown(event)
        }
        val handled = super.dispatchTouchEvent(event)
        // Follow only the cursor gesture accepted during dispatch, not long presses on other keys.
        loupe.drive(event, resizing)
        // A long-press popup (grid or menu) is torn down by the key's Up/Cancel gesture. If that
        // gesture never reaches the key — a second finger, an intercepted move or a window swap —
        // the popup stays on screen after the finger is lifted. Clean it up on every final event.
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            popup.dismissAll()
        }
        return handled || heightEdge == EdgeIntent.WAIT
    }

    /**
     * G38: show/hide/move the loupe from the raw touch stream.
     *
     * Dispatch observes the whole gesture; only a drag accepted by [CursorTouchpad] renders.
     */

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // 用户反馈 ②：preedit 行若不在 IME 触摸区（九键已移到候选条），这里兜底转发。
            val strip = preedit.ui.root
            preeditTapArmed = false
            if (strip.visibility == View.VISIBLE && strip.width > 0 && strip.height > 0) {
                val loc = IntArray(2)
                strip.getLocationOnScreen(loc)
                preeditTapArmed = event.rawX >= loc[0] && event.rawY >= loc[1] &&
                    event.rawX <= loc[0] + strip.width * strip.scaleX &&
                    event.rawY <= loc[1] + strip.height * strip.scaleY
            }
            detectResize(event)
            twoFingerTap = false
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            if (!resizing) resize = null
            if (event.pointerCount == 2) {
                // 三.8: two-finger tap = undo. Arm it only when *both* fingers start inside the
                // candidate bar. Fast two-thumb typing always lands on the keys, and the old
                // "any two fingers within 350ms" rule deleted the last committed word on most
                // quick taps (reported as "快速打字会删掉已输入的内容").
                val bar = android.graphics.Rect()
                val location = IntArray(2)
                rootView.getLocationOnScreen(location)
                val origin = IntArray(2)
                getLocationOnScreen(origin)
                val inBar = kawaiiBar.view.getGlobalVisibleRect(bar).also {
                    bar.offset(location[0] - origin[0], location[1] - origin[1])
                } &&
                    bar.contains(event.getX(0).toInt(), event.getY(0).toInt()) &&
                    bar.contains(event.getX(1).toInt(), event.getY(1).toInt())
                twoFingerTap = inBar
                twoFingerDownAt = System.currentTimeMillis()
                twoFingerStartX = event.rawX
                twoFingerStartY = event.rawY
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && twoFingerTap) {
            twoFingerTap = false
            val elapsed = System.currentTimeMillis() - twoFingerDownAt
            if (elapsed <= 300 &&
                kotlin.math.hypot(event.rawX - twoFingerStartX, event.rawY - twoFingerStartY) <= dp(24).toFloat()
            ) {
                service.undoLastCommit()
                return true
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) twoFingerTap = false
        if (beginResize(event)) return true
        if (!resizing && (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL)) resize = null
        if (!resizing && cursorTouchpad.onIntercept(event)) return true
        return super.onInterceptTouchEvent(event)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 用户反馈 ②：preedit 行在部分布局里收不到子视图触摸，UP 时用屏幕坐标自己命中转发。
        if (preeditTapArmed && !resizing && event.actionMasked == MotionEvent.ACTION_UP) {
            preeditTapArmed = false
            if (preedit.ui.handleTap(event.rawX, event.rawY)) return true
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) preeditTapArmed = false
        val gesture = resize ?: return cursorTouchpad.onTouch(event) || super.onTouchEvent(event)
        val action = event.actionMasked
        val cancelled = action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
        if (!gesture.active && !beginResize(event)) {
            if (cancelled || action == MotionEvent.ACTION_UP) resize = null
            return true
        }
        if (cancelled) {
            rollbackResize(gesture)
            if (gesture is KeyboardResize.OneHand || gesture is KeyboardResize.Floating && gesture.latest != null)
                updateKeyboardSize()
            if (gesture is KeyboardResize.OneHand) requestLayout()
            return true
        }
        when (gesture) {
            is KeyboardResize.OneHand -> resizeOneHand(gesture, event)
            is KeyboardResize.Floating -> resizeFloating(gesture, event)
        }
        return true
    }

    private fun resizeFloating(gesture: KeyboardResize.Floating, event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1) {
            if (gesture.latest == null && !gesture.crossesSlop(event.rawX, event.rawY, touchSlopPx)) return
            val maxY = (height - liftInset).coerceAtLeast(0).toFloat()
            val minY = visiblePreeditHeight.toFloat().coerceIn(0f, maxY)
            val extras = (if (kawaiiBar.view.visibility == VISIBLE) kawaiiBar.view.height else 0) +
                floatingDragHandle.height + windowManager.additionalHeightPx
            val next = FloatingKeyboardPlacement.resize(gesture.bounds, gesture.edges,
                gesture.dx(event.rawX), gesture.dy(event.rawY), width.toFloat(), minY, maxY,
                FloatingLayoutProfiles.minimumWidthPx(width) { dp(it) }.toFloat(),
                (dp(FloatingLayoutProfiles.MIN_HEIGHT_DP) + extras).toFloat())
            val density = resources.displayMetrics.density
            floatingWidthDp = (next.width / density).roundToInt()
            floatingKeysHeightDp = ((next.height - extras) / density).roundToInt().coerceAtLeast(1)
            gesture.latest = next
            pendingResizeOrigin = FloatingKeyboardPlacement.Point(next.left, next.top)
            updateKeyboardSize()
        } else if (event.actionMasked == MotionEvent.ACTION_UP) {
            endResize()
            val rect = gesture.latest ?: return
            val bounds = FloatingKeyboardPlacement.bounds(width, height, rect.width.toInt(), rect.height.toInt(),
                visiblePreeditHeight, liftInset)
            floatingPosition = bounds.position(rect.left, rect.top)
            saveFloatingProfile()
        }
    }

    private fun resizeOneHand(gesture: KeyboardResize.OneHand, event: MotionEvent) {
        val action = event.actionMasked
        if (action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP) return
        val next = gesture.original.resize(handSide, gesture.edges, gesture.dx(event.rawX),
            gesture.dy(event.rawY), width, gesture.height, dp(280))
        if (next != handLayout) {
            handLayout = next
            updateKeyboardSize()
            requestLayout()
        }
        if (action == MotionEvent.ACTION_MOVE) return
        if (handLayout != gesture.original) floatingPrefs.edit()
            .putFloat(handPrefix + "width", handLayout.width)
            .putFloat(handPrefix + "height", handLayout.height).apply()
        endResize()
    }

    private fun endResize() {
        resize = null
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun rollbackResize(gesture: KeyboardResize) {
        when (gesture) {
            is KeyboardResize.OneHand -> handLayout = gesture.original
            is KeyboardResize.Floating -> restoreFloatingProfile(gesture.original)
        }
        pendingResizeOrigin = null
        endResize()
    }

    private val drag = FloatingDragHandle(
        service, { keyboardView }, { tabletSmallKeyboard }, { floatingPosition }, ::floatingBounds,
        { floatingPosition = it; placeFloatingKeyboard() }, ::saveFloatingProfile,
    )
    private val floatingDragActive get() = drag.active
    /** Abort an in-flight gesture before changing coordinate systems or input mode. */
    private fun cancelFloatingGesture() {
        cancelHeightEdge()
        val gesture = resize
        if (gesture?.active == true) rollbackResize(gesture) else resize = null
        if (floatingDragActive) {
            val time = android.os.SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(time, time, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { floatingDragHandle.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
        }
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val next = floatingScope(newConfig)
        cancelFloatingGesture()
        pendingResizeOrigin = null
        if (profileScope != next) {
            loadFloatingProfile(next)
            handLayout = readHandLayout()
        }
        updateKeyboardSize()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!keyboardViewReady || w <= 0 || h <= 0) return
        if (oldw != w) cancelHeightEdge()
        // A split-screen divider can move without changing the keyboard child's own size.
        if ((tabletSmallKeyboard || oneHand) && (resizing || floatingDragActive)) cancelFloatingGesture()
        // A width-only split-screen change can cross the compact threshold in docked mode.
        if (w != oldw || h != oldh) updateKeyboardSize()
    }
    private var floatingSafeBottom = 0
    // The vivo launcher listens to drags starting near the lower edge, including
    // horizontal ones. Leave its gesture strip clear without changing saved lift.
    private var searchInset = 0
    private val liftInset get() = maxOf(floatingSafeBottom, searchInset)
    private val visiblePreeditHeight get() = if (preedit.ui.root.visibility == VISIBLE) preedit.ui.root.height else 0
    /** Latest [EditorInfo] of the session; drives [updateStripPlacement]. */
    private var hostEditorInfo: EditorInfo? = null

    /**
     * Placement of the preedit / candidate strip: above the keyboard by default, inside the
     * keyboard surface for fullscreen-extract and browser omnibox hosts (see
     * [CandidateBarPlacement]). Kept as a field so incoming panel events can be filtered without
     * re-querying the host on every frame.
     */
    private var stripPlacement: StripPlacementResult =
        CandidateBarPlacement.resolve(CandidateBarPlacement.signalsFrom(null, fullscreenExtract = false))

    /**
     * How the local preedit row takes part in the strip (see [CandidateBarPlacement.preeditLayout]).
     * Inside the keyboard the row is folded into the candidate bar, so it can neither add a row
     * above the keyboard nor slide past the bar onto the toolbar.
     */
    private var stripPreeditLayout: StripPreeditLayout =
        CandidateBarPlacement.preeditLayout(CandidateBarPlacement.signalsFrom(null, false), 0)

    /** Base alpha of the preedit row, captured before it is hidden for composing hosts. */
    private var preeditBaseAlpha = -1f

    /** Downward offset of the preedit row; one band height puts it inside the candidate bar. */
    private fun stripInsideOffsetY(): Float = stripPreeditLayout.preeditOffsetY.toFloat()

    /**
     * Apply [stripPreeditLayout] to the preedit row. The row is capped to the strip band and hidden
     * (zero height + zero alpha) while the host paints the composing string itself: touching
     * `visibility` here would only fight `PreeditComponent`, which owns it.
     */
    internal fun refreshStripPreedit() = applyStripPreeditLayout()

    /**
     * 用户反馈（r18）：九键本地音节串回到候选条上方的独立条带，与 26 键同一套布局；
     * 之前「九键 → 折叠条带」的分支撤销（条带触摸由 [stripTouchableRegion] 扩区解决）。
     */
    private fun applyStripPreeditLayout() {
        // Attaching T9 can synchronously clear preedit during construction.
        // Replay once the host exists.
        if (!keyboardViewReady) return
        val root = preedit.ui.root
        preedit.ui.applyNineKeyStripStyle(keyboardWindow.activeKeyboard is NineKeySentenceKeyboard)
        val inTranslation = translationSlot.visibility == View.VISIBLE
        if (inTranslation) {
            service.showTranslationPreedit(if (root.visibility == View.VISIBLE) preedit.ui.translationPreedit else "")
        }
        val drawLocal = !inTranslation && stripPreeditLayout.drawLocalPreedit
        if (preeditBaseAlpha < 0f) preeditBaseAlpha = root.alpha.takeIf { it > 0f } ?: 1f
        root.alpha = if (drawLocal) preeditBaseAlpha else 0f
        val rowHeight = when {
            !drawLocal -> 0
            stripPreeditLayout.maxPreeditHeight > 0 -> stripPreeditLayout.maxPreeditHeight
            else -> ViewGroup.LayoutParams.WRAP_CONTENT
        }
        // Avoid requestLayout loops: the layout listener also calls back in here.
        val lp = root.layoutParams
        if (lp != null && lp.height != rowHeight) {
            lp.height = rowHeight
            root.layoutParams = lp
        }
        placeFloatingKeyboard()
        syncStripTapPopup()
    }

    /**
     * Re-resolve [stripPlacement] and the preedit row layout for the current host. Called on every
     * `startInput` and whenever window insets are (re)applied, so a rotation or a window resize
     * cannot leave a stale placement behind.
     */
    private fun updateStripPlacement() {
        val signals = CandidateBarPlacement.signalsFrom(
            hostEditorInfo,
            // Fcitx5 currently never enters the extract/fullscreen UI, but the host signal is
            // still consulted so the decision stays correct if that ever changes.
            fullscreenExtract = runCatching { service.onEvaluateFullscreenMode() }.getOrDefault(false),
        )
        val next = CandidateBarPlacement.resolve(signals)
        // No candidate bar means no band to fold the preedit row into.
        val stripBand = if (windowManager.hideOrdinaryBar) 0 else dp(KawaiiBarComponent.HEIGHT)
        val nextPreedit = CandidateBarPlacement.preeditLayout(signals, stripBand, floating = tabletSmallKeyboard)
        val moved = next != stripPlacement
        stripPlacement = next
        // An inside-keyboard strip is drawn over the keyboard surface, so it must be on top of it;
        // the popup layer is brought back afterwards to keep key popups above everything.
        if (moved && next.insideKeyboard) {
            preedit.ui.root.bringToFront()
            popup.root.bringToFront()
        }
        if (nextPreedit != stripPreeditLayout) {
            stripPreeditLayout = nextPreedit
            applyStripPreeditLayout()
        } else if (moved) {
            placeFloatingKeyboard()
        }
        Timber.d(
            "strip-place pkg=%s type=0x%x noExtract=%b fullscreen=%b inside=%b drawLocal=%b band=%d cap=%d offY=%d",
            hostEditorInfo?.packageName, hostEditorInfo?.inputType ?: 0,
            signals.noExtractUi, signals.fullscreenExtract, next.insideKeyboard,
            nextPreedit.drawLocalPreedit, nextPreedit.stripHeight,
            nextPreedit.maxPreeditHeight, nextPreedit.preeditOffsetY
        )
    }

    /**
     * Strip away auxiliary text (already committed characters) when the host cannot give us a
     * trustworthy cursor rectangle: only the remaining composing string may be painted, otherwise
     * the strip repeats the `候选shu chu` residue on top of the host input box.
     */
    private fun stripPanel(data: FcitxEvent.InputPanelEvent.Data): FcitxEvent.InputPanelEvent.Data {
        if (StripPreeditText.showsAuxiliaryText(stripPlacement.hostCursorRectTrusted)) return data
        if (data.auxUp.isEmpty()) return data
        return data.copy(auxUp = FormattedText.Empty)
    }
    private fun floatingBounds() = org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement.bounds(
        width,height,keyboardView.width,keyboardView.height,
        if(preedit.ui.root.visibility==VISIBLE) preedit.ui.root.height else 0,liftInset)
    private fun placeFloatingKeyboard() {
        if (!keyboardViewReady) return
        val strip = preedit.ui.root
        val scale = if (oneHand) fittedHandLayout().height else 1f
        if (keyboardView.scaleX != scale || strip.scaleX != scale) {
            keyboardView.pivotX = 0f
            keyboardView.pivotY = 0f
            strip.pivotX = 0f
            strip.pivotY = 0f
            keyboardView.scaleX = scale
            keyboardView.scaleY = scale
            strip.scaleX = scale
            strip.scaleY = scale
        }
        if (oneHand) {
            val left = handLayout.left(width, keyboardView.width * scale, handSide)
            val top = keyboardView.bottom - keyboardView.height * scale
            keyboardView.translationX = left - keyboardView.left
            keyboardView.translationY = top - keyboardView.top
            strip.translationX = left - strip.left
            strip.translationY = top - strip.top + (stripInsideOffsetY() - strip.height) * scale
            return
        }
        if (!tabletSmallKeyboard) {
            keyboardView.translationX = 0f
            keyboardView.translationY = 0f
            preedit.ui.root.translationX = 0f
            // Inside-keyboard mode pushes the strip down so it ends up at the keyboard top edge
            // instead of hanging above it (and outside the region reported to the host).
            preedit.ui.root.translationY=stripInsideOffsetY()
            return
        }
        if(width<=0 || height<=0 || keyboardView.width<=0 || keyboardView.height<=0) return
        val bounds = floatingBounds()
        pendingResizeOrigin?.let { floatingPosition = bounds.position(it.x, it.y) }
        if (!keyboardView.isLayoutRequested) pendingResizeOrigin = null
        val point=bounds.point(floatingPosition)
        keyboardView.translationX=point.x-keyboardView.left
        keyboardView.translationY=point.y-keyboardView.top
        preedit.ui.root.translationX=keyboardView.translationX
        preedit.ui.root.translationY=keyboardView.translationY+stripInsideOffsetY()
    }
    /**
     * 用户反馈（r18）：九键音节条带位于键盘上方，默认 IME 窗口的触摸区从键盘顶开始，
     * 条带内的 DOWN 进不来。把条带矩形并入键盘矩形，交给 onComputeInsets 作为可触摸区域。
     */
    internal fun stripTouchableRegion(): android.graphics.Region? {
        if (oneHand) return floatingTouchableRegion()
        if (tabletSmallKeyboard || keyboardWindow.activeKeyboard !is NineKeySentenceKeyboard) return null
        return KeyboardRegions.strip(preedit.ui.root, keyboardView)
    }

    internal fun floatingTouchableRegion() = KeyboardRegions.floating(keyboardView, preedit.ui.root)

    private val floatingDragHandle by lazy { drag.create(context, theme) }

    @Keep
    private val onKeyboardSizeChangeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        if (keyboardSizePrefs.any { it.key == key }) {
            updateKeyboardSize()
        }
    }

    private val deck = KeyboardDeck(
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
            applyStripPreeditLayout()
            updateKeyboardSize()
        }
    }

    internal fun clearTranslationKeys() {
        (keyboardWindow.activeKeyboard as? NineKeySentenceKeyboard)?.clearLocalSessionOnSwitch("translation")
        org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates.clear()
    }

    val keyboardView: View

    /** False until [keyboardView] is assigned in init; early strip layout must not touch it. */
    private var keyboardViewReady = false

    private val cursorTouchpad by lazy {
        CursorTouchpad(
            keyboardView, service, dp(12).toFloat(),
            kawaiiBar.view.height + dp(2).toFloat(),
            excludedView = keyboardHeightDragHandle,
            excludedLift = bottomPaddingSpace.grip,
            nativeComposition = { preedit.nativeCompositionForCursor }
        )
    }

    private val loupe = CursorLoupe(this, preedit, { cursorTouchpad }, dp(120), dp(12).toFloat())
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

        keyboardView = deck.create(floatingDragHandle)
        keyboardViewReady = true
        applyStripPreeditLayout()

        windowManager.onAdditionalHeightChanged = { updateKeyboardSize() }
        preedit.onPreviewVisibilityChanged = { kawaiiBar.onLiftContentChanged?.invoke() }
        kawaiiBar.onLiftContentChanged = {
            if (bottomPaddingSpace.shortcutsVisible &&
                (kawaiiBar.view.visibility == GONE) != hideTopBar()) updateKeyboardSize()
        }
        // A floating IME can resize while retaining the same service and theme.
        // Recompute only on actual width changes to avoid a layout feedback loop.
        keyboardView.addOnLayoutChangeListener { _, left, top, right, bottom, _, oldTop, _, oldBottom ->
            val measuredWidth = right - left
            // 切换布局（26 键 ↔ 九键、中 ↔ 英）时宽度常常不变而高度会变；只比宽度会让
            // windowManager 一直用旧的键盘高度，表现为「候选条还在、键区整片空白」。
            val heightChanged = (bottom - top) != (oldBottom - oldTop)
            if (measuredWidth > 0 && (measuredWidth != observedKeyboardWidth || heightChanged)) {
                observedKeyboardWidth = measuredWidth
                updateKeyboardSize()
            }
        }
        updateKeyboardSize()

        add(preedit.ui.root, lParams(matchParent, wrapContent) {
            above(keyboardView)
            centerHorizontally()
        })
        preedit.ui.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncStripTapPopup()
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

        // Opt-in diagnosis for the isolated G26 lane; only dimensions/visibility are logged.
        // Enable before opening the IME with log.tag.G26Geometry=DEBUG.
        if (android.util.Log.isLoggable("G26Geometry", android.util.Log.DEBUG)) {
            var remaining = 8
            keyboardView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (remaining > 0) {
                    remaining--
                    keyboardView.post {
                        val keys = windowManager.view
                        val child = keys.getChildAt(0)
                        android.util.Log.i("G26Geometry", "root=${width}x${height} keyboard=${keyboardView.width}x${keyboardView.height}" +
                            " bar=${kawaiiBar.view.width}x${kawaiiBar.view.height}" +
                            " handle=${keyboardHeightDragHandle.width}x${keyboardHeightDragHandle.height}" +
                            " keys=${keys.width}x${keys.height} keysVisibility=${keys.visibility} keysShown=${keys.isShown}" +
                            " childCount=${keys.childCount} child=${child?.width}x${child?.height} childVisibility=${child?.visibility}" +
                            " base=$lastAdaptiveKeysHeightPx ratio=${liveHeightDragRatio ?: InputToolPreferences.keyboardHeightDragRatio(service)}")
                    }
                }
            }
        }
        keyboardPrefs.registerOnChangeListener(onKeyboardSizeChangeListener)
        org.fcitx.fcitx5.android.input.candidates.CandidatePinyin.prepare()
        keyboardHeightScalePrefs.registerOnSharedPreferenceChangeListener(
            onKeyboardHeightScaleChangeListener
        )
        addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> placeFloatingKeyboard() }
        keyboardView.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> placeFloatingKeyboard() }
        preedit.ui.root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (tabletSmallKeyboard && bottom - top != oldBottom - oldTop) updateKeyboardSize()
            else placeFloatingKeyboard()
        }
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

    private fun hideTopBar() = windowManager.hideOrdinaryBar ||
        (!tabletSmallKeyboard && bottomPaddingSpace.shortcutsVisible && !preedit.awaitingTypedKeys &&
            kawaiiBar.collapseForLift(windowManager.isMainKeyboard))

    private fun updateKeyboardSize() {
        val glass = ThemeManager.glassActive
        // Dictation embeds real keys. Keep their bottom edge and shortcuts aligned with
        // the main keyboard. Voice over handwriting still belongs to the board.
        val active = windowManager.currentInputWindow
        val dockedVoice = !tabletSmallKeyboard && active is VoiceWindow
        val fillLift = !tabletSmallKeyboard && !windowManager.isMainKeyboard && !dockedVoice
        bottomPaddingSpace.visibility = if (fillLift || tabletSmallKeyboard) View.GONE else View.VISIBLE
        // Voice hides the bar without discarding its translation draft. A hidden pill must
        // not reserve space above the shared background while the microphone is active.
        val hideTop = hideTopBar()
        val panel = translationSlot.takeIf { !hideTop && it.visibility == View.VISIBLE }?.getChildAt(0)
        val barHeight = deck.layoutSurfaces(glass, tabletSmallKeyboard, panel)
        val metrics = resources.displayMetrics
        val targetWidth = when {
            tabletSmallKeyboard -> floatingWidthPx()
            oneHand -> fittedHandLayout().layoutWidth(width.takeIf { it > 0 } ?: metrics.widthPixels)
            else -> ViewGroup.LayoutParams.MATCH_PARENT
        }
        val keyboardParams = deck.layoutWidths(targetWidth, tabletSmallKeyboard, panel != null && !glass, barHeight)
        val adaptiveSize = resolveKeyboardSize(if (oneHand) width else targetWidth)
        val stripHeight = deck.layoutStrip(glass, tabletSmallKeyboard, hideTop)
        val bands = KeyboardDeckSizing.Bands(
            sizingHeight, liftInset, barHeight, stripHeight, windowManager.additionalHeightPx, hideTop)
        val heights = if (tabletSmallKeyboard) {
            deckSizing.floating(adaptiveSize, bands, visiblePreeditHeight, floatingKeysHeightDp)
        } else {
            val screen = resources.configuration.screenHeightDp
            val configured = if (screen > 0) dp(screen) else metrics.heightPixels
            deckSizing.docked(adaptiveSize, bands, configured, dp(bottomPaddingSpace.requestedDp()),
                search = searchInset > 0, voice = dockedVoice)
        }
        if (floatingDragHandle.layoutParams != null && floatingDragHandle.layoutParams.height != heights.handle)
            floatingDragHandle.updateLayoutParams<LayoutParams> { height = heights.handle }
        val paddingHeight = heights.lift
        if (tabletSmallKeyboard && keyboardParams != null) {
            // Pin the floating surface height. During the initial pass it may not have params yet.
            val surfaceHeight = heights.panel + bands.visibleToolbar + heights.handle
            if (keyboardParams.height != surfaceHeight) {
                keyboardParams.height = surfaceHeight
                keyboardView.layoutParams = keyboardParams
            }
        }
        val paddingBottom = if (tabletSmallKeyboard) 0 else liftInset
        deck.layoutLift(paddingHeight, paddingBottom)
        deck.layoutPanel(active, adaptiveSize.sidePaddingPx, glass, tabletSmallKeyboard,
            fillLift, heights, paddingBottom, floatingSafeBottom)
        deck.layoutPreedit(adaptiveSize.sidePaddingPx, glass, panel != null, barHeight, stripPlacement.insideKeyboard)
        placeFloatingKeyboard()
        rememberLockedSize()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val oldSafeBottom = floatingSafeBottom
        floatingSafeBottom=getNavBarBottomInset(insets)
        val paddingBottom = if (tabletSmallKeyboard) 0 else liftInset
        val paddingParams = bottomPaddingSpace.layoutParams as LayoutParams
        val sameBottom = paddingParams.bottomMargin == paddingBottom
        startupFrameProbe?.let { probe ->
            val bucket = probe.bucket()
            probe.insetsCalls[bucket]++
            if (sameBottom) probe.insetsSame[bucket]++
        }
        if (!sameBottom) {
            paddingParams.bottomMargin = paddingBottom
            bottomPaddingSpace.layoutParams = paddingParams
        }
        if (oldSafeBottom != floatingSafeBottom) {
            cancelFloatingGesture()
            updateKeyboardSize()
        } else placeFloatingKeyboard()
        // Insets can change without a new session (rotation, split screen, browser chrome
        // moving), so the strip placement is re-resolved here as well.
        updateStripPlacement()
        return insets
    }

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
        hostEditorInfo = info
        val safeEdge = if (service.isVivoGlobalSearch) dp(20) else 0
        if (searchInset != safeEdge) {
            searchInset = safeEdge
            updateKeyboardSize()
        }
        updateStripPlacement()
        broadcaster.onStartInput(info, capFlags)
        returnKeyDrawable.updateDrawableOnEditorInfo(info)
        if (focusChangeResetKeyboard || !restarting) {
            windowManager.attachWindow(KeyboardWindow)
        }
        modes.startInput(virtualKeyboard)
        rememberLockedSize()
    }

    fun finishInput() {
        cancelFloatingGesture()
        ink.reset()
        startupMonitor.clear()
        ink.close()
        loupe.dismiss()
        kawaiiBar.onEditorHidden()
        horizontalCandidate.onEditorHidden()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterInputOwner)
        characterInputOwner = 0L
        hostEditorInfo = null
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
                val panel = stripPanel(it.data)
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

    private fun syncStripTapPopup() {
        // The compact touch region already includes the strip. A separate PopupWindow
        // would stay at its old screen coordinates while the keyboard is translated.
        if (tabletSmallKeyboard || oneHand) stripOverlay.dismiss()
        else stripOverlay.sync(preedit.ui.root, keyboardView, keyboardWindow.activeKeyboard is NineKeySentenceKeyboard)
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
            rememberLockedSize()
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
        cancelFloatingGesture()
        floatingDragHandle.isPressed = false
        resize = null
        isDisposed = true
        ThemeManager.inputSessionActive = false
        customBackground.sessionActive = false
        kawaiiBar.stopSystemBackdrop()
        keyboardPrefs.unregisterOnChangeListener(onKeyboardSizeChangeListener)
        keyboardHeightScalePrefs.unregisterOnSharedPreferenceChangeListener(
            onKeyboardHeightScaleChangeListener
        )
        modes.finishInput()
        // clear DynamicScope, implies that InputView should not be attached again after detached.
        scope.clear()
        super.onDetachedFromWindow()
    }

}
