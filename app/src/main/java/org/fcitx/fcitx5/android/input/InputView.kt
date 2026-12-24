/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input


import org.fcitx.fcitx5.android.design.DesignTokens
import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.View.OnClickListener
import android.view.WindowInsets
import android.view.MotionEvent
import org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.ImageView
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.view.updateLayoutParams
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.separateDeck
import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import org.fcitx.fcitx5.android.input.translation.DraftViewport
import org.fcitx.fcitx5.android.data.theme.keyboardBackdrop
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
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightPolicy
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
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.unset
import org.fcitx.fcitx5.android.utils.withAppLocale
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import kotlin.math.min
import kotlin.math.roundToInt
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import timber.log.Timber
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.withTheme
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable

/** REL-3 resync reads one bounded candidate window; the engine total is reported separately. */
private const val PANEL_RESYNC_CANDIDATES = 24

/** G26: tallest dragged keyboard, as a share of the IME viewport, so the host app stays visible. */
private const val MAX_DRAG_VIEWPORT_SHARE = 0.62f

/** G26: shortest dragged keys area; below this the key rows stop fitting. */
private const val MIN_DRAG_KEYS_DP = 120

@SuppressLint("ViewConstructor")
class InputView(
    service: FcitxInputMethodService,
    fcitx: FcitxConnection,
    initialTheme: Theme
) : BaseInputView(service, fcitx, initialTheme) {

    private val keyBorder by ThemeManager.prefs.keyBorder
    /** 候选栏（View）只能在主线程更新，纠正回调来自后台协程。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    private val startupMonitor = StartupFrameMonitor(this) { service.inputSessionId }
    private val startupFrameProbe get() = startupMonitor.startupFrameProbe

    private val inkModes by lazy { org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.of(context) }
    private var inkKeyboardAdded = false
    private val inkModeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.KEY_ENABLED) {
            inkKeyboardAdded = inkModes.snapshot().handwritingAdded
            bottomPaddingSpace.refresh()
            if (!inkKeyboardAdded) {
                forgetInkStart()
                keyboardHandwriting?.close()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        inkModes.addListener(inkModeListener)
        inkKeyboardAdded = inkModes.snapshot().handwritingAdded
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

    private val customBackground = KeyboardBackdropView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }

    private val placeholderOnClickListener = OnClickListener { }

    // use clickable view as padding, so MotionEvent can be split to padding view and keyboard view
    private val leftPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val rightPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val bottomPaddingSpace = org.fcitx.fcitx5.android.input.toolbar.LiftBar(
        service, theme, ::updateKeyboardSize, ::runLiftTool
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
    private val popup = PopupComponent()
    private val punctuation = PunctuationComponent()
    private val returnKeyDrawable = ReturnKeyDrawableComponent()
    private val preeditEmptyState = PreeditEmptyStateComponent()
    private val preedit = PreeditComponent()
    // Visibility callbacks can run synchronously during view construction.
    private val stripOverlay = org.fcitx.fcitx5.android.input.preedit.StripTapPopup(this) { x, y ->
        preedit.ui.handleTap(x, y)
    }

    private val commonKeyActionListener = CommonKeyActionListener()
    private val modes = InputModeController()
    private val windowManager = InputWindowManager()
    private val kawaiiBar = KawaiiBarComponent()
    private fun runLiftTool(id: String) = kawaiiBar.runLiftTool(id)
    private val horizontalCandidate = HorizontalCandidateComponent()
    private val keyboardWindow = KeyboardWindow()
    private val transfer = LayoutCompositionTransfer(service, modes, keyboardWindow, fcitx)
    private var keyboardHandwriting: org.fcitx.fcitx5.android.input.handwriting.KeyboardHandwritingOverlay? = null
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
                val values = getCandidates(0, PANEL_RESYNC_CANDIDATES)
                post applySnapshot@{
                    if (!isAttachedToWindow || !handleEvents || session != service.inputSessionId ||
                        connection !== service.currentInputConnection || revision != nativePresentationRevision
                    ) return@applySnapshot
                    broadcaster.onInputPanelUpdate(stripPanel(panel))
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

    private val keyboardHeightPercent = keyboardPrefs.keyboardHeightPercent
    private val keyboardHeightPercentLandscape = keyboardPrefs.keyboardHeightPercentLandscape
    private val keyboardSidePadding = keyboardPrefs.keyboardSidePadding
    private val keyboardSidePaddingLandscape = keyboardPrefs.keyboardSidePaddingLandscape
    private val keyboardBottomPadding = keyboardPrefs.keyboardBottomPadding
    private val keyboardBottomPaddingLandscape = keyboardPrefs.keyboardBottomPaddingLandscape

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
    private val keyboardHeightDragHandle = KeyboardHeightDragHandle(
        themedContext,
        colorProvider = { theme.candidateTextColor },
        baselineHeightPx = { lastAdaptiveKeysHeightPx },
        currentRatio = { liveHeightDragRatio ?: InputToolPreferences.keyboardHeightDragRatio(service) },
        onRatioChanged = { ratio -> onKeyboardHeightDrag(ratio) },
        onRatioCommitted = { ratio -> onKeyboardHeightDragFinished(ratio) },
        onRatioCancelled = { onKeyboardHeightDragCancelled() }
    ).apply { id = View.generateViewId() }

    private val keyboardSizePrefs = listOf(
        keyboardHeightPercent,
        keyboardHeightPercentLandscape,
        keyboardSidePadding,
        keyboardSidePaddingLandscape,
        keyboardBottomPadding,
        keyboardBottomPaddingLandscape,
    )

    private fun resolveKeyboardSize(): KeyboardViewportSizing.Size {
        val config = resources.configuration
        val metrics = resources.displayMetrics
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        val percent = (if (landscape) keyboardHeightPercentLandscape else keyboardHeightPercent).getValue()
        // Item 103: give the candidate row and keys more vertical room when the user
        // increases the system font size. The saved preference stays untouched and the
        // boost is capped so the keyboard cannot swallow the host app.
        val fontScaleBoost = min(config.fontScale.coerceAtLeast(1f), 1.25f)
        val userPercent = percent * fontScaleBoost
        // G118: the keys are sized from the screen width (42%..52%) with a three-tier user
        // scale. The saved portrait/landscape percent stays as an upper bound: it is what the
        // user explicitly chose, and in landscape it is what keeps the keyboard from exceeding
        // the short screen (width-proportional sizing alone would fill the whole window).
        val widthDp = if (config.screenWidthDp > 0) config.screenWidthDp
            else (metrics.widthPixels / metrics.density).roundToInt()
        val heightScale = InputToolPreferences.keyboardHeightScale(service)
        val policyHeightPx = dp(KeyboardHeightPolicy.heightDp(widthDp, heightScale))
        val policyPercent = if (metrics.heightPixels > 0)
            policyHeightPx * 100f / metrics.heightPixels else userPercent
        // 只有用户显式选了「紧凑/宽松」才让宽度基准生效；标准档保留历史行为（屏高百分比），
        // 否则升级后所有用户键盘都会无故变矮一截。
        val effectivePercent = if (heightScale == KeyboardHeightPolicy.SCALE_DEFAULT) {
            userPercent.roundToInt().coerceIn(10, 90)
        } else {
            min(userPercent, policyPercent).roundToInt().coerceIn(10, 90)
        }
        val sidePadding = dp((if (landscape) keyboardSidePaddingLandscape else keyboardSidePadding).getValue())
        val bottomPadding = dp((if (landscape) keyboardBottomPaddingLandscape else keyboardBottomPadding).getValue())
        // The IME viewport can resize without recreating the service (split/floating
        // mode). Neither width signal claims knowledge of the host app's window.
        val configWidth = if (config.screenWidthDp > 0)
            (config.screenWidthDp * metrics.density).toInt() else 0
        val configHeight = if (config.screenHeightDp > 0)
            (config.screenHeightDp * metrics.density).toInt() else 0
        // On a tablet, the system may report full-display width for a floating
        // app. The explicit small keyboard mode supplies a reliable narrower
        // viewport when the target app's window bounds are unavailable to an IME.
        val requestedWidth = if (tabletSmallKeyboard)
            floatingWidthPx()
        else keyboardView.width
        val auto = KeyboardViewportSizing.resolve(
            metrics.widthPixels, requestedWidth, configWidth,
            metrics.heightPixels, configHeight, effectivePercent, sidePadding, bottomPadding,
            sizingHeight, metrics.density
        )
        return if (tabletSmallKeyboard) KeyboardViewportSizing.manualCompact(auto, requestedWidth) else auto
    }

    /**
     * G26: scale the keys height by the multiplier the user dragged out.
     *
     * Only the keys area is scaled; the candidate bar, the bottom padding band and the window
     * decorations keep their sizes, so dragging does not change what the keyboard is made of.
     * The drag cap is applied here rather than in [KeyboardViewportSizing] because that class is
     * shared with the tablet panel and knows nothing about this gesture.
     */
    private fun applyKeyboardHeightDrag(base: KeyboardViewportSizing.Size): KeyboardViewportSizing.Size {
        lastAdaptiveKeysHeightPx = base.keyboardHeightPx
        // The floating tablet panel has its own height model (clamped to the host window, with its
        // own drag handle), so the to-edge gesture only applies to the docked keyboard.
        if (tabletSmallKeyboard) return base
        val ratio = liveHeightDragRatio ?: InputToolPreferences.keyboardHeightDragRatio(service)
        if (ratio == KeyboardHeightDragPolicy.DEFAULT_RATIO) return base
        // Keep at least part of the window for the host application. The compact/split-screen caps
        // inside the sizer are taken with the saved height, so they cannot bound a dragged one.
        val viewportPx = sizingHeight.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val maxKeysPx = (viewportPx * MAX_DRAG_VIEWPORT_SHARE).toInt().coerceAtLeast(base.keyboardHeightPx)
        val minKeysPx = min(dp(MIN_DRAG_KEYS_DP), maxKeysPx)
        return base.withKeyboardHeight(
            KeyboardHeightDragPolicy.heightPx(base.keyboardHeightPx, ratio, minKeysPx, maxKeysPx)
        )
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
    private var tabletSmallKeyboard = service.tabletSmallKeyboardMode() &&
        resources.configuration.smallestScreenWidthDp >= 600

    fun setTabletSmallKeyboard(enabled: Boolean) {
        val next = enabled && resources.configuration.smallestScreenWidthDp >= 600
        if (tabletSmallKeyboard == next) return
        if (!next) cancelFloatingGesture()
        tabletSmallKeyboard = next
        if (!next) {
            floatingDragHandle.isPressed = false
            pendingResizeOrigin = null
            resizing = false
            resizeEdges = 0
        }
        updateKeyboardSize()
        // Entering/leaving the floating panel changes whether the pinyin row may be folded into
        // the candidate bar, so the strip decision must be re-resolved with the new mode.
        updateStripPlacement()
    }

    fun refreshSmallKeyboardIndicator() {
        kawaiiBar.markSmallKeyboard(service.tabletSmallKeyboardMode())
    }

    private var observedKeyboardWidth = -1

    private val floatingPrefs = service.getSharedPreferences("tablet-ime-layout", android.content.Context.MODE_PRIVATE)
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
    private val initialProfile = floatingProfiles.load(profileScope)
    private var floatingPosition = FloatingKeyboardPlacement.Position(initialProfile.x, initialProfile.y)
    private var floatingWidthDp = initialProfile.widthDp
    private var floatingKeysHeightDp = initialProfile.keysHeightDp
    private fun saveFloatingProfile() = floatingProfiles.save(profileScope,
        FloatingLayoutProfiles.Snapshot(floatingPosition.x, floatingPosition.y, floatingWidthDp, floatingKeysHeightDp))
    private fun loadFloatingProfile(scope: FloatingLayoutProfiles.Scope) {
        val profile = floatingProfiles.load(scope)
        profileScope = scope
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
            .coerceIn(dp(280).coerceAtMost(viewportWidth), viewportWidth)
        else KeyboardViewportSizing.compactWidthPx(viewportWidth, metrics.density)
    }
    private var resizeEdges = 0
    private var resizing = false

    /** 用户反馈 ②：DOWN 落在 preedit 行矩形内时置位，UP 时把点击转发给 PreeditUi。 */
    private var preeditTapArmed = false
    private var resizeMoved = false
    private var resizeDownX = 0f
    private var resizeDownY = 0f
    private var resizeStart = FloatingKeyboardPlacement.Rect(0f, 0f, 0f, 0f)
    private var resizeStartWidthDp = 0
    private var resizeStartKeysHeightDp = 0
    private var resizeStartPosition = FloatingKeyboardPlacement.Position()
    private var resizeLastRect: FloatingKeyboardPlacement.Rect? = null
    private var twoFingerDownAt = 0L
    private var twoFingerStartX = 0f
    private var twoFingerStartY = 0f
    private var twoFingerTap = false
    private fun detectResize(event: MotionEvent) {
        resizeEdges = 0
        if (!tabletSmallKeyboard) return
        val x = event.x - keyboardView.x
        val y = event.y - keyboardView.y
        val edge = dp(22)
        if (x !in 0f..keyboardView.width.toFloat() || y !in 0f..keyboardView.height.toFloat()) return
        // v0.5.8 平板小窗反馈: the whole top/bottom/left/right border is a resize zone, not just
        // the four corners. Each axis is detected independently, so a corner simply yields both
        // bits and a diagonal drag still scales both dimensions. When the surface is narrower
        // than twice the hit target the two zones overlap, so the closer one wins and neither
        // side becomes unreachable. Taps are unaffected because a resize only starts once the
        // drag passes touch slop (see onInterceptTouchEvent).
        val nearLeft = x <= edge
        val nearRight = keyboardView.width - x <= edge
        when {
            nearLeft && nearRight -> if (x <= keyboardView.width - x) resizeEdges = resizeEdges or 1
                else resizeEdges = resizeEdges or 2
            nearLeft -> resizeEdges = resizeEdges or 1
            nearRight -> resizeEdges = resizeEdges or 2
        }
        val nearTop = y <= edge
        val nearBottom = keyboardView.height - y <= edge
        when {
            nearTop && nearBottom -> if (y <= keyboardView.height - y) resizeEdges = resizeEdges or 4
                else resizeEdges = resizeEdges or 8
            nearTop -> resizeEdges = resizeEdges or 4
            nearBottom -> resizeEdges = resizeEdges or 8
        }
        // The bottom centre belongs to the drag handle: let the handle win there so moving the
        // window keeps working while the rest of the bottom border resizes it.
        if (resizeEdges and 8 != 0) {
            val handle = android.graphics.Rect()
            if (floatingDragHandle.getGlobalVisibleRect(handle) &&
                handle.contains(event.rawX.toInt(), event.rawY.toInt())
            ) resizeEdges = resizeEdges and 8.inv()
        }
        if (resizeEdges == 0) return
        resizeDownX = event.rawX; resizeDownY = event.rawY
        resizeStart = FloatingKeyboardPlacement.Rect(keyboardView.x, keyboardView.y,
            keyboardView.x + keyboardView.width, keyboardView.y + keyboardView.height)
        resizeStartWidthDp = floatingWidthDp
        resizeStartKeysHeightDp = floatingKeysHeightDp
        resizeStartPosition = floatingPosition
        resizeLastRect = null
    }
    private var inkStart: MotionEvent? = null
    private fun forgetInkStart() {
        inkStart?.recycle()
        inkStart = null
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_MOVE) forgetInkStart()
        val start = inkStart
        if (start != null && event.actionMasked == MotionEvent.ACTION_MOVE) {
            val dx = event.x - start.x
            val dy = event.y - start.y
            val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
            if (event.pointerCount != 1 || event.eventTime - start.eventTime >= 280L) {
                forgetInkStart()
            } else if (dx * dx + dy * dy > slop * slop) {
                // Keep taps and long presses on the keys. Transfer a stroke to the ink pad.
                if (openInk()) {
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    popup.dismissAll()
                    super.dispatchTouchEvent(start)
                }
                forgetInkStart()
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            customBackground.noteTap()
            if ((event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                    event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) &&
                inkKeyboardAdded && keyboardHandwriting?.isOpen != true && !keyboardWindow.hasLocalInput &&
                windowManager.isMainKeyboard && InputToolPreferences.handwritingOnKeyboard(context) &&
                InputToolPreferences.enabled(context, InputToolPreferences.Tool.HANDWRITING)) {
                val keyboard = keyboardWindow.activeKeyboard
                if (keyboard is org.fcitx.fcitx5.android.input.keyboard.TextKeyboard || keyboard is NineKeySentenceKeyboard) {
                    val key = requireNotNull(keyboard)
                    val area = android.graphics.Rect()
                    if (key.getGlobalVisibleRect(area)) {
                        area.bottom = minOf(area.bottom, area.top + key.bottomRowTop)
                        val point = IntArray(2)
                        getLocationInWindow(point)
                        if (area.contains(event.x.toInt() + point[0], event.y.toInt() + point[1])) {
                            val hit = key.handwritingTapTarget(event.x + point[0] - area.left, event.y + point[1] - area.top)
                            if (hit?.id != org.fcitx.fcitx5.android.R.id.button_backspace) {
                                if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) openInk()
                                else inkStart = MotionEvent.obtain(event)
                            }
                        }
                    }
                }
            }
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
        return handled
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
                    event.rawX <= loc[0] + strip.width && event.rawY <= loc[1] + strip.height
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            resizing = false; resizeMoved = false; detectResize(event)
            twoFingerTap = false
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            resizeEdges = 0
            if (event.pointerCount == 2) {
                // 三.8: two-finger tap = undo. Arm it only when *both* fingers start inside the
                // candidate bar. Fast two-thumb typing always lands on the keys, and the old
                // "any two fingers within 350ms" rule deleted the last committed word on most
                // quick taps (reported as "快速打字会删掉已输入的内容").
                val bar = android.graphics.Rect()
                val location = IntArray(2)
                kawaiiBar.view.getLocationOnScreen(location)
                val inBar = kawaiiBar.view.getGlobalVisibleRect(bar).also {
                    bar.offset(-location[0], -location[1])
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
        if (event.actionMasked == MotionEvent.ACTION_MOVE && resizeEdges != 0 && event.pointerCount == 1 &&
            kotlin.math.abs(event.rawX - resizeDownX) + kotlin.math.abs(event.rawY - resizeDownY) > android.view.ViewConfiguration.get(context).scaledTouchSlop) {
            resizing = true
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) resizeEdges = 0
        if (!resizing && cursorTouchpad.onIntercept(event)) return true
        return super.onInterceptTouchEvent(event)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 用户反馈 ②：preedit 行在部分布局里收不到子视图触摸，UP 时用屏幕坐标自己命中转发。
        if (preeditTapArmed && event.actionMasked == MotionEvent.ACTION_UP) {
            preeditTapArmed = false
            if (preedit.ui.handleTap(event.rawX, event.rawY)) return true
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) preeditTapArmed = false
        if (!resizing && resizeEdges != 0) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) return true
            if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1 &&
                kotlin.math.abs(event.rawX - resizeDownX) + kotlin.math.abs(event.rawY - resizeDownY) > android.view.ViewConfiguration.get(context).scaledTouchSlop) {
                resizing = true
                parent?.requestDisallowInterceptTouchEvent(true)
            } else if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
                event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                resizeEdges = 0
                return true
            } else return true
        }
        if (!resizing && cursorTouchpad.onTouch(event)) return true
        if (!resizing) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1) {
            if (!resizeMoved && kotlin.math.abs(event.rawX - resizeDownX) + kotlin.math.abs(event.rawY - resizeDownY) <= android.view.ViewConfiguration.get(context).scaledTouchSlop) return true
            resizeMoved = true
            val maxY = (height - floatingSafeBottom).coerceAtLeast(0).toFloat()
            val minY = (if (preedit.ui.root.visibility == VISIBLE) preedit.ui.root.height.toFloat() else 0f)
                .coerceIn(0f, maxY)
            val extras = kawaiiBar.view.height + floatingDragHandle.height + windowManager.additionalHeightPx
            val next = FloatingKeyboardPlacement.resize(resizeStart, resizeEdges,
                event.rawX - resizeDownX, event.rawY - resizeDownY, width.toFloat(), minY, maxY,
                dp(280).toFloat(), (dp(160) + extras).toFloat())
            floatingWidthDp = (next.width / resources.displayMetrics.density).toInt()
            floatingKeysHeightDp = ((next.height - extras) / resources.displayMetrics.density).toInt().coerceAtLeast(1)
            resizeLastRect = next
            pendingResizeOrigin = FloatingKeyboardPlacement.Point(next.left, next.top)
            updateKeyboardSize()
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val completed = event.actionMasked == MotionEvent.ACTION_UP
            resizing = false; resizeEdges = 0
            parent?.requestDisallowInterceptTouchEvent(false)
            if (!completed && resizeMoved) {
                floatingWidthDp = resizeStartWidthDp
                floatingKeysHeightDp = resizeStartKeysHeightDp
                floatingPosition = resizeStartPosition
                pendingResizeOrigin = null
                updateKeyboardSize()
            } else if (completed && resizeMoved) {
                resizeLastRect?.let { rect ->
                    val bounds = FloatingKeyboardPlacement.bounds(width, height, rect.width.toInt(), rect.height.toInt(),
                        if (preedit.ui.root.visibility == VISIBLE) preedit.ui.root.height else 0, floatingSafeBottom)
                    floatingPosition = bounds.position(rect.left, rect.top)
                }
                saveFloatingProfile()
            }
            resizeLastRect = null
        }
        return true
    }
    private val drag = FloatingDragHandle(
        service, { keyboardView }, { tabletSmallKeyboard }, { floatingPosition }, ::floatingBounds,
        { floatingPosition = it; placeFloatingKeyboard() }, ::saveFloatingProfile,
    )
    private val floatingDragActive get() = drag.active
    /** Abort an in-flight gesture before changing coordinate systems or input mode. */
    private fun cancelFloatingGesture() {
        if (resizing) {
            resizing = false
            resizeEdges = 0
            floatingWidthDp = resizeStartWidthDp
            floatingKeysHeightDp = resizeStartKeysHeightDp
            floatingPosition = resizeStartPosition
            pendingResizeOrigin = null
            resizeLastRect = null
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        resizeEdges = 0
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
        if (profileScope != next) loadFloatingProfile(next)
        updateKeyboardSize()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!keyboardViewReady || w <= 0 || h <= 0) return
        // A split-screen divider can move without changing the keyboard child's own size.
        if (tabletSmallKeyboard && (resizing || floatingDragActive)) cancelFloatingGesture()
        if (tabletSmallKeyboard || h != oldh) updateKeyboardSize()
    }
    private var floatingSafeBottom = 0
    // The vivo launcher listens to drags starting near the lower edge, including
    // horizontal ones. Leave its gesture strip clear without changing saved lift.
    private var searchInset = 0
    private val liftInset get() = maxOf(floatingSafeBottom, searchInset)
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
        if(preedit.ui.root.visibility==VISIBLE) preedit.ui.root.height else 0,floatingSafeBottom)
    private fun placeFloatingKeyboard() {
        if (!keyboardViewReady) return
        if (!tabletSmallKeyboard) {
            keyboardView.translationX=0f;keyboardView.translationY=0f
            preedit.ui.root.translationX=0f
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

    internal val translationSlot = android.widget.FrameLayout(themedContext).apply {
        id = View.generateViewId()
        visibility = View.GONE
    }

    private fun layoutTranslationPill(detached: Boolean, panelHeight: Int) {
        val inset = if (detached) dp(8) else 0
        val slot = translationSlot.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return
        val rail = translationRail.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return
        val slotHeight = if (detached) panelHeight else ViewGroup.LayoutParams.WRAP_CONTENT
        val railHeight = if (detached) panelHeight else ViewGroup.LayoutParams.MATCH_PARENT
        if (slot.height != slotHeight || slot.marginStart != inset) {
            slot.height = slotHeight
            slot.marginStart = inset
            slot.marginEnd = inset
            translationSlot.layoutParams = slot
        }
        if (rail.height != railHeight || rail.marginStart != inset) {
            rail.height = railHeight
            rail.marginStart = inset
            translationRail.layoutParams = rail
        }
        val radius = if (detached) dp(26f) else 0f
        roundSurface(translationSlot, radius)
        translationSlot.elevation = if (detached) dp(3f) else 0f
        translationRail.elevation = translationSlot.elevation + dp(2f)
        if (!detached) translationSlot.background = null
        else if (translationSlot.background == null) {
            translationSlot.background = pillBackground(theme)
        }
    }

    private fun pillBackground(palette: Theme): android.graphics.drawable.Drawable {
        val radius = dp(26f)
        val base = palette.barColor
        fun tintAt(alpha: Int) = androidx.core.graphics.ColorUtils.setAlphaComponent(base, alpha)
        val tint = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(tintAt(202), tintAt(if (palette.isDark) 176 else 158), tintAt(194))
        ).apply {
            cornerRadius = radius
            setStroke(dp(1), if (palette.isDark) 0x6099bada else 0x66ffffff)
        }
        return palette.glassKeySurface(tint, radius, dp(1))
    }

    internal val translationRail = android.widget.FrameLayout(themedContext).apply {
        id = View.generateViewId()
        visibility = View.GONE
        elevation = dp(2).toFloat()
    }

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
            keyboardView, service, dp(18).toFloat(), dp(12).toFloat(),
            kawaiiBar.view.height + dp(2).toFloat(),
            excludedView = keyboardHeightDragHandle,
            nativeComposition = { preedit.nativeCompositionForCursor }
        )
    }

    private val loupe = CursorLoupe(this, preedit, { cursorTouchpad }, dp(120), dp(12).toFloat())
    private val cursorMagnifier get() = loupe.view
    private val magnifierDiameterPx get() = loupe.diameter

    /** r19: 九键本地会话不经过引擎，切走时要能找到实例做收尾。 */
    private var nineKeyKeyboardRef: NineKeySentenceKeyboard? = null
    private var lastKeyboardWasNineKey: Boolean = false

    init {
        // MUST call before any operation
        setupScope()
        customBackground.directInputActive = true // All IME panels share this backdrop.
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
        keyboardWindow.dismissHandwritingOverlay = { keyboardHandwriting?.close() }
        // 用户反馈 ②：26/9 键切换后立即重算独立 preedit 条（九键下折叠）。
        nineKeyKeyboardRef = keyboardWindow.activeKeyboard as? NineKeySentenceKeyboard
        lastKeyboardWasNineKey = nineKeyKeyboardRef != null
        keyboardWindow.onActiveKeyboardChanged = {
            val nineKeyNow = keyboardWindow.activeKeyboard as? NineKeySentenceKeyboard
            if (lastKeyboardWasNineKey && nineKeyNow == null) clearNineKeySessionOnLayoutSwitch()
            if (nineKeyNow != null) {
                nineKeyKeyboardRef = nineKeyNow
                transfer.adoptPinyinCompositionIntoNineKey(nineKeyNow)
            }
            lastKeyboardWasNineKey = nineKeyNow != null
            refreshStripPreedit()
        }
        modes.closeHandwritingOnKeyboard = { keyboardHandwriting?.close() }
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

        theme.bind(customBackground) { view, palette ->
            view.imageDrawable = palette.keyboardBackdrop(context, keyBorder, allowMotion = true)
            view.applyGlassOverlay(palette)
        }

        keyboardView = constraintLayout {
            // allow MotionEvent to be delivered to keyboard while pressing on padding views.
            // although it should be default for apps targeting Honeycomb (3.0, API 11) and higher,
            // but it's not the case on some devices ... just set it here
            isMotionEventSplittingEnabled = true
            add(customBackground, lParams(0, 0) {
                topOfParent()
                bottomOfParent()
                startOfParent()
                endOfParent()
            })
            add(floatingDragHandle, lParams(dp(64),dp(48)) {
                bottomOfParent()
                centerHorizontally()
            })
            // The translation pill and strip share a host, with independent glass surfaces.
            kawaiiBar.view.addView(translationSlot, android.widget.FrameLayout.LayoutParams(matchParent, wrapContent))
            kawaiiBar.view.addView(translationRail, android.widget.FrameLayout.LayoutParams(
                dp(KawaiiBarComponent.LANGUAGE_WIDTH), matchParent, android.view.Gravity.START))
            add(kawaiiBar.view, lParams(matchParent, dp(KawaiiBarComponent.HEIGHT)) {
                topOfParent()
                centerHorizontally()
            })
            // v5.1 A2 / M-39: keep the grab band 20dp inside the window edges; the side strips
            // stay free for the system back gesture and are not part of the drag hit area.
            add(keyboardHeightDragHandle, lParams(0, dp(KeyboardHeightDragHandle.STRIP_HEIGHT_DP)) {
                below(kawaiiBar.view)
                startOfParent()
                endOfParent()
                marginStart = dp(KeyboardHeightDragHandle.EDGE_GUARD_DP)
                marginEnd = dp(KeyboardHeightDragHandle.EDGE_GUARD_DP)
            })
            add(leftPaddingSpace, lParams {
                below(kawaiiBar.view)
                startOfParent()
                above(floatingDragHandle)
            })
            add(rightPaddingSpace, lParams {
                below(kawaiiBar.view)
                endOfParent()
                above(floatingDragHandle)
            })
            add(windowManager.view, lParams {
                below(keyboardHeightDragHandle)
                above(bottomPaddingSpace)
                /**
                 * set start and end constrain in [updateKeyboardSize]
                 */
            })
            add(bottomPaddingSpace, lParams {
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
                above(floatingDragHandle)
            })
        }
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

    private class SurfaceOutline(val radius: Float) : android.view.ViewOutlineProvider() {
        override fun getOutline(view: View, outline: android.graphics.Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private fun roundSurface(view: View, radius: Float) {
        val rounded = radius > 0f
        if (view.clipToOutline != rounded) view.clipToOutline = rounded
        // Android already rebuilds the outline on size changes.
        if (rounded && (view.outlineProvider as? SurfaceOutline)?.radius != radius) {
            view.outlineProvider = SurfaceOutline(radius)
        }
    }

    override fun applyTheme(palette: Theme) {
        super.applyTheme(palette)
        if (keyboardViewReady) {
            if (ThemeManager.glassActive && translationSlot.visibility == VISIBLE)
                translationSlot.background = pillBackground(palette)
            updateKeyboardSize()
        }
    }

    private fun hideTopBar() = windowManager.hideOrdinaryBar ||
        (!tabletSmallKeyboard && bottomPaddingSpace.shortcutsVisible && !preedit.awaitingTypedKeys &&
            kawaiiBar.collapseForLift(windowManager.isMainKeyboard))

    private fun updateKeyboardSize() {
        val glass = ThemeManager.glassActive
        // Docked tools use the lift for content. Keep the saved lift for the next keyboard.
        val fillLift = !tabletSmallKeyboard && !windowManager.isMainKeyboard
        bottomPaddingSpace.visibility = if (fillLift) View.GONE else View.VISIBLE
        val photoDeck = theme.separateDeck
        val backgroundTopToTop = if (glass) LayoutParams.PARENT_ID else LayoutParams.UNSET
        val backgroundTopToBottom = when {
            glass -> LayoutParams.UNSET
            photoDeck -> keyboardHeightDragHandle.id
            else -> kawaiiBar.view.id
        }
        val panel = translationSlot.takeIf { it.visibility == View.VISIBLE }?.getChildAt(0)
        val detached = glass && panel != null
        // The three language actions share the pill. Keep the candidate strip on the deck.
        val gap = dp(8)
        val backgroundTopMargin = DraftViewport.deckOffset(glass, panel?.minimumHeight, dp(84), gap)
        val panelHeight = if (detached) backgroundTopMargin - gap else panel?.minimumHeight ?: 0
        layoutTranslationPill(detached, panelHeight)
        val backgroundBottomToBottom = if (tabletSmallKeyboard) LayoutParams.UNSET else LayoutParams.PARENT_ID
        val backgroundBottomToTop = if (tabletSmallKeyboard) floatingDragHandle.id else LayoutParams.UNSET
        val backgroundParams = customBackground.layoutParams as LayoutParams
        val sameBackground = backgroundParams.topToTop == backgroundTopToTop &&
            backgroundParams.topToBottom == backgroundTopToBottom && backgroundParams.topMargin == backgroundTopMargin &&
            backgroundParams.bottomToBottom == backgroundBottomToBottom && backgroundParams.bottomToTop == backgroundBottomToTop
        startupFrameProbe?.let { probe ->
            val bucket = probe.bucket()
            probe.sizeCalls[bucket]++
            if (sameBackground) probe.backgroundSame[bucket]++
        }
        floatingDragHandle.visibility=if(tabletSmallKeyboard) VISIBLE else GONE
        roundSurface(keyboardView, if (glass) dp(22f) else 0f)
        if (!sameBackground) {
            backgroundParams.topToTop = backgroundTopToTop
            backgroundParams.topToBottom = backgroundTopToBottom
            backgroundParams.topMargin = backgroundTopMargin
            backgroundParams.bottomToBottom = backgroundBottomToBottom
            backgroundParams.bottomToTop = backgroundBottomToTop
            customBackground.layoutParams = backgroundParams
        }
        roundSurface(customBackground, when { detached -> dp(22f); glass -> 0f; tabletSmallKeyboard -> dp(20f); photoDeck -> dp(16f); else -> 0f })
        roundSurface(windowManager.view, if (tabletSmallKeyboard) dp(20).toFloat() else 0f)
        val barHeight = dp(KawaiiBarComponent.HEIGHT) + if (detached) backgroundTopMargin else panelHeight
        roundSurface(kawaiiBar.view, when {
            glass -> 0f
            panel != null -> minOf(dp(44f), barHeight / 2f)
            else -> dp(DesignTokens.Radius.capsule.toFloat())
        })
        val metrics = resources.displayMetrics
        val targetWidth = if (tabletSmallKeyboard)
            floatingWidthPx()
        else ViewGroup.LayoutParams.MATCH_PARENT
        val keyboardParams = keyboardView.layoutParams as? LayoutParams
        if (keyboardParams != null && (keyboardParams.width != targetWidth ||
                (!tabletSmallKeyboard && keyboardParams.height != ViewGroup.LayoutParams.WRAP_CONTENT))) {
            keyboardParams.width = targetWidth
            if (!tabletSmallKeyboard) keyboardParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            keyboardView.layoutParams = keyboardParams
        }
        val inset = if (panel != null && !detached) dp(6) else 0
        val barWidth = if (panel == null || detached) targetWidth else if (tabletSmallKeyboard) targetWidth - inset * 2 else 0
        val barParams = kawaiiBar.view.layoutParams as? LayoutParams
        if (barParams != null && (barParams.width != barWidth || barParams.height != barHeight ||
                barParams.marginStart != inset)) {
            barParams.width = barWidth
            barParams.height = barHeight
            barParams.marginStart = inset
            barParams.marginEnd = inset
            kawaiiBar.view.layoutParams = barParams
        }
        if (preedit.ui.root.layoutParams != null && preedit.ui.root.layoutParams.width != targetWidth)
            preedit.ui.root.updateLayoutParams<LayoutParams> { width = targetWidth }
        val adaptiveSize = applyKeyboardHeightDrag(resolveKeyboardSize())
        // GONE removes pixels, touch targets and occupied height; height=0 means MATCH_CONSTRAINT here.
        // The gone anchor retains its top constraint so existing below(...) constraints stay stable.
        val hideTop = hideTopBar()
        kawaiiBar.view.visibility = if (hideTop) View.GONE else View.VISIBLE
        kawaiiBar.view.importantForAccessibility = if (hideTop) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        // G26: no bar means no grab strip; the floating tablet panel keeps its own resize handle.
        keyboardHeightDragHandle.visibility =
            if (kawaiiBar.view.visibility == View.VISIBLE && !tabletSmallKeyboard) View.VISIBLE
            else View.GONE
        // The candidate row must stay above the keys: in the floating panel the bar and the keys
        // are separate surfaces and a row added later would otherwise paint over the candidates.
        if (kawaiiBar.view.visibility == View.VISIBLE) {
            val barParent = kawaiiBar.view.parent as? android.view.ViewGroup
            if (barParent != null && barParent.indexOfChild(kawaiiBar.view) != barParent.childCount - 1)
                barParent.bringChildToFront(kawaiiBar.view)
        }
        val toolbarHeight = if (kawaiiBar.view.visibility == View.VISIBLE) barHeight else 0
        val requestedHeight = if (tabletSmallKeyboard && floatingKeysHeightDp > 0)
            dp(floatingKeysHeightDp) else adaptiveSize.keyboardHeightPx
        val handleHeight = if (tabletSmallKeyboard) KeyboardViewportSizing.floatingHandleHeightPx(
            height, floatingSafeBottom,
            if (preedit.ui.root.visibility == View.VISIBLE) preedit.ui.root.height else 0,
            toolbarHeight, windowManager.additionalHeightPx, minOf(dp(120), requestedHeight), dp(48), dp(24)
        ) else dp(48)
        if (floatingDragHandle.layoutParams != null && floatingDragHandle.layoutParams.height != handleHeight)
            floatingDragHandle.updateLayoutParams<LayoutParams> { this.height = handleHeight }
        val keysHeight = if (tabletSmallKeyboard) KeyboardViewportSizing.floatingKeysHeightPx(
            height, floatingSafeBottom,
            if (preedit.ui.root.visibility == View.VISIBLE) preedit.ui.root.height else 0,
            toolbarHeight, handleHeight, windowManager.additionalHeightPx,
            if (floatingKeysHeightDp > 0) dp(120) else 1, requestedHeight
        ) else KeyboardViewportSizing.dockedKeysHeightPx(
            sizingHeight, liftInset, toolbarHeight,
            if (hideTop) 0 else dp(KeyboardHeightDragHandle.STRIP_HEIGHT_DP),
            windowManager.additionalHeightPx, requestedHeight
        )
        val baseHeight = keysHeight + windowManager.additionalHeightPx
        if (tabletSmallKeyboard && keyboardParams != null) {
            // Pin the floating surface height. During the initial pass it may not have params yet.
            val surfaceHeight = baseHeight + toolbarHeight + handleHeight
            if (keyboardParams.height != surfaceHeight) {
                keyboardParams.height = surfaceHeight
                keyboardView.layoutParams = keyboardParams
            }
        }
        val lift = dp(bottomPaddingSpace.requestedDp())
        val screen = resources.configuration.screenHeightDp
        val configured = if (screen > 0) dp(screen) else resources.displayMetrics.heightPixels
        val viewport = sizingHeight.takeIf { it > 0 }?.coerceAtMost(configured) ?: configured
        // Reserve room for composition even while the idle strip is collapsed.
        val available = (viewport - liftInset - baseHeight - barHeight -
            dp(KeyboardHeightDragHandle.STRIP_HEIGHT_DP) - dp(48)).coerceAtLeast(0)
        // Only reserve the shortfall to the safe grip position. Count navigation
        // insets and the existing lift toward it, including on three-button devices.
        val minLift = if (searchInset > 0) maxOf(dp(20), dp(44) - liftInset) else dp(20)
        val paddingHeight = when {
            tabletSmallKeyboard -> 0
            adaptiveSize.tiny -> adaptiveSize.bottomPaddingPx
            else -> minOf(maxOf(minLift, if (lift == 0) adaptiveSize.bottomPaddingPx else lift), available)
        }
        val paddingBottom = if (tabletSmallKeyboard) 0 else liftInset
        val paddingParams = bottomPaddingSpace.layoutParams as LayoutParams
        if (paddingParams.height == paddingHeight && paddingParams.bottomMargin == paddingBottom) {
            startupFrameProbe?.let { it.paddingSame[it.bucket()]++ }
        } else {
            paddingParams.height = paddingHeight
            paddingParams.bottomMargin = paddingBottom
            bottomPaddingSpace.layoutParams = paddingParams
        }
        val sidePadding = adaptiveSize.sidePaddingPx
        val hasSidePadding = sidePadding != 0
        val paddingVisibility = if (hasSidePadding) VISIBLE else GONE
        leftPaddingSpace.visibility = paddingVisibility
        rightPaddingSpace.visibility = paddingVisibility
        if (hasSidePadding) {
            if (leftPaddingSpace.layoutParams.width != sidePadding)
                leftPaddingSpace.updateLayoutParams { width = sidePadding }
            if (rightPaddingSpace.layoutParams.width != sidePadding)
                rightPaddingSpace.updateLayoutParams { width = sidePadding }
        }
        val windowParams = windowManager.view.layoutParams as LayoutParams
        val parentEdge = if (hasSidePadding) LayoutParams.UNSET else LayoutParams.PARENT_ID
        val startToEnd = if (hasSidePadding) leftPaddingSpace.id else LayoutParams.UNSET
        val endToStart = if (hasSidePadding) rightPaddingSpace.id else LayoutParams.UNSET
        // A docked window without side padding already spans the parent width.
        // MATCH_PARENT avoids a second ConstraintLayout measurement of the key tree.
        val windowWidth = if (!tabletSmallKeyboard && !hasSidePadding)
            ViewGroup.LayoutParams.MATCH_PARENT else LayoutParams.MATCH_CONSTRAINT
        // Carry the panel surface behind the navigation inset. Only the controls need
        // safe padding. The extra search grip clearance belongs to the main keyboard.
        val active = windowManager.currentInputWindow
        val coverBottom = fillLift && (active is org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow ||
            active is org.fcitx.fcitx5.android.input.status.StatusAreaWindow)
        val safeBottom = if (coverBottom) floatingSafeBottom.coerceIn(0, paddingBottom) else 0
        when (active) {
            is org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow -> active.setSafeBottom(safeBottom)
            is org.fcitx.fcitx5.android.input.status.StatusAreaWindow -> active.setSafeBottom(safeBottom)
            else -> Unit
        }
        val outerBottom = if (coverBottom) 0 else paddingBottom
        val windowHeight = KeyboardViewportSizing.panelHeightPx(baseHeight, paddingHeight, fillLift) +
            (paddingBottom - outerBottom)
        if (windowParams.width != windowWidth || windowParams.height != windowHeight ||
            windowParams.goneBottomMargin != outerBottom ||
            windowParams.startToStart != parentEdge ||
            windowParams.endToEnd != parentEdge || windowParams.startToEnd != startToEnd ||
            windowParams.endToStart != endToStart) {
            windowParams.width = windowWidth
            windowParams.height = windowHeight
            windowParams.goneBottomMargin = outerBottom
            windowParams.startToStart = parentEdge
            windowParams.endToEnd = parentEdge
            windowParams.startToEnd = startToEnd
            windowParams.endToStart = endToStart
            windowManager.view.layoutParams = windowParams
        }
        // Start on the straight top edge of the rounded strip. Keep the popup hit area
        // aligned by padding its container instead of translating the visible text.
        val cornerInset = when {
            stripPlacement.insideKeyboard -> 0
            glass -> dp(22)
            panel != null -> minOf(dp(44), barHeight / 2)
            else -> dp(DesignTokens.Radius.capsule)
        }
        val previewInset = maxOf(sidePadding, cornerInset)
        preedit.ui.root.setPadding(previewInset, 0, previewInset, 0)
        val barPadding = if (panel == null) sidePadding else 0
        kawaiiBar.view.setPadding(barPadding, 0, barPadding, 0)
        placeFloatingKeyboard()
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
        startupMonitor.arm(info, virtualKeyboard)
        loupe.dismiss()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterInputOwner)
        characterInputOwner = org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.openInput()
        ThemeManager.inputSessionActive = true
        customBackground.sessionActive = true
        modes.preparePreferences()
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
    }

    fun finishInput() {
        startupMonitor.clear()
        keyboardHandwriting?.close()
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
                keyboardHandwriting?.onEditorStateChanged()
                broadcaster.onClientPreeditUpdate(it.data)
            }
            is FcitxEvent.InputPanelEvent -> {
                nativePresentationRevision++
                // In omnibox / fullscreen-extract hosts the strip must show the remaining pinyin
                // only: auxiliary text repeats characters the field already committed.
                val panel = stripPanel(it.data)
                if (!PreeditLifecycle.refusesPreedit(panel.preedit.toString()))
                    preeditEmptyState.updatePreeditEmptyState(preedit = panel.preedit)
                keyboardHandwriting?.onEditorStateChanged()
                broadcaster.onInputPanelUpdate(panel)
                loupe.refreshIfVisible()
            }
            is FcitxEvent.IMChangeEvent -> {
                broadcaster.onImeUpdate(it.data)
            }
            is FcitxEvent.StatusAreaEvent -> {
                punctuation.updatePunctuationMapping(it.data.actions)
                broadcaster.onStatusAreaUpdate(it.data.actions)
            }
            else -> {}
        }
    }

    fun updateSelection(start: Int, end: Int) {
        keyboardHandwriting?.onEditorStateChanged()
        broadcaster.onSelectionUpdate(start, end)
    }

    internal fun onHostCommit() = horizontalCandidate.onHostCommit()

    internal fun refreshEmojiSuggestion() = kawaiiBar.refreshEmojiSuggestion()

    private fun openInk(): Boolean {
        val overlay = keyboardHandwriting ?: org.fcitx.fcitx5.android.input.handwriting.KeyboardHandwritingOverlay(
            service, keyboardWindow.handwritingOverlayHost, kawaiiBar.view, kawaiiBar::showLocalStrip, theme,
            { pad, x, y ->
                keyboardWindow.activeKeyboard?.let { keyboard ->
                    val padLocation = IntArray(2).also(pad::getLocationInWindow)
                    val keyLocation = IntArray(2).also(keyboard::getLocationInWindow)
                    keyboard.handwritingTapTarget(
                        x + padLocation[0] - keyLocation[0],
                        y + padLocation[1] - keyLocation[1],
                    )
                }
            },
            { keyboardWindow.activeKeyboard?.bottomRowTop ?: 0 },
            { windowManager.isMainKeyboard }, { preeditEmptyState.isEmpty }
        ).also { keyboardHandwriting = it }
        return overlay.open()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        return kawaiiBar.handleInlineSuggestions(response)
    }

    private fun syncStripTapPopup() {
        stripOverlay.sync(preedit.ui.root, keyboardView, keyboardWindow.activeKeyboard is NineKeySentenceKeyboard)
    }

    /** 用户反馈 r19：九键本地会话不经过引擎，切到 26 键时必须手动收尾（条带/候选/浮层）。 */
    private fun clearNineKeySessionOnLayoutSwitch() {
        // M-23：本地数字串对应的字母读音是「原串」。先取出来，清掉本地候选后
        // 把它重新送回拼音引擎，让 26 键用同一串重算候选——全程不提交。
        val letters = org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates.preedit()
            ?.filter { it in 'a'..'z' || it in 'A'..'Z' }
            ?.takeIf { it.isNotEmpty() }
        nineKeyKeyboardRef?.clearLocalSessionOnSwitch(keyboardWindow.currentLayoutName)
        nineKeyKeyboardRef = null
        stripOverlay.dismiss()
        // 候选条持有的是本地 pushed texts，不随引擎清空而刷新，这里直接清一次。
        horizontalCandidate.adapter.updateCandidates(emptyArray(), 0, IntArray(0))
        if (letters != null) transfer.replayNineKeyLettersIntoEngine(letters.lowercase())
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
        if (visibility != View.VISIBLE) hideCandidateSurfaces("window-visibility-gone")
        // IME 窗口隐藏时浮层必须一起收起，不能留在屏幕上拦截触摸。
        if (visibility != View.VISIBLE) stripOverlay.dismiss()
    }

    override fun onDetachedFromWindow() {
        inkModes.removeListener(inkModeListener)
        forgetInkStart()
        forgetInkStart()
        hideCandidateSurfaces("detached")
        stripOverlay.dismiss()
        startupMonitor.clear()
        keyboardHandwriting?.close()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterInputOwner)
        characterInputOwner = 0L
        cancelFloatingGesture()
        floatingDragHandle.isPressed = false
        resizing = false
        resizeEdges = 0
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
