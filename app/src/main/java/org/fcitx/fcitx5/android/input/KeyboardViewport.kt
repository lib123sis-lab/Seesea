/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.MotionEvent
import android.view.View
import android.view.View.VISIBLE
import android.view.ViewGroup
import android.view.WindowInsets
import androidx.annotation.Keep
import androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import kotlin.math.roundToInt
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import org.fcitx.fcitx5.android.data.keyboard.FloatingLayoutProfiles
import org.fcitx.fcitx5.android.data.keyboard.OneHandLayout
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutPreferences
import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.input.keyboard.KeyboardSizing
import org.fcitx.fcitx5.android.input.voice.VoiceWindow
import splitties.dimensions.dp

/** Sizing and placement state for a single keyboard, including uncommitted drag/resize edits. */
internal class KeyboardViewport(private val host: InputView) {
    private val service get() = host.service
    private val context get() = host.context
    private val theme get() = host.theme
    private val width get() = host.width
    private val height get() = host.height
    private val resources get() = host.resources
    private val parent get() = host.parent
    private val keyboardView get() = host.keyboardView
    private val keyboardViewReady get() = host.keyboardViewReady
    private val windowManager get() = host.windowManager
    private val kawaiiBar get() = host.kawaiiBar
    private val keyboardWindow get() = host.keyboardWindow
    private val preedit get() = host.preedit
    private val bottomPaddingSpace get() = host.bottomPaddingSpace
    private val deck get() = host.deck
    private val translationSlot get() = host.translationSlot
    private val heightGesture get() = host.heightGesture
    private val touchSlopPx get() = host.touchSlopPx
    private val cursorTouchpad get() = host.cursorTouchpad
    private val startupFrameProbe get() = host.startupFrameProbe
    private val hostEditorInfo get() = host.strip.hostEditorInfo
    private val stripPlacement get() = host.strip.stripPlacement
    private fun stripInsideOffsetY() = host.strip.stripInsideOffsetY()
    private fun updateStripPlacement() = host.strip.updateStripPlacement()
    private fun dp(value: Int) = host.dp(value)
    private fun requestLayout() = host.requestLayout()

    // A docked tablet IME wraps its content. Its measured height includes the
    // current preedit and must never become the next pass's available height.
    // The framework can measure twice, passing the first result as AT_MOST
    // on the second pass. Use configuration bounds for both passes.
    private val sizingHeight: Int
        get() = KeyboardViewportSizing.viewportHeightPx(
            host.layoutParams?.height == ViewGroup.LayoutParams.WRAP_CONTENT && !tabletSmallKeyboard,
            height, dp(resources.configuration.screenHeightDp), resources.displayMetrics.heightPixels
        )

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
    val keyboardHeightDragHandle = KeyboardHeightDragHandle(
        host.themedContext,
        colorProvider = { theme.candidateTextColor },
        baselineHeightPx = { lastAdaptiveKeysHeightPx },
        currentRatio = { liveHeightDragRatio ?: InputToolPreferences.keyboardHeightDragRatio(service) },
        onRatioChanged = { ratio -> onKeyboardHeightDrag(ratio) },
        onRatioCommitted = { ratio -> onKeyboardHeightDragFinished(ratio) },
        onRatioCancelled = { onKeyboardHeightDragCancelled() }
    ).apply {
        id = View.generateViewId()
        host.controlGestures.bindHandle(this, heightHandleKey, dp(KeyboardHeightDragHandle.DEADZONE_DP))
    }

    fun refreshHeightHandle() {
        // Keep the strip's constraints and height in hidden and disabled modes.
        keyboardHeightDragHandle.showPill =
            host.controlGestures.refreshHandle(keyboardHeightDragHandle, heightHandleKey) == HandleMode.ENABLED
    }

    private val keyboardSizePrefs = with(host.keyboardPrefs) {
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
    val tabletSmallKeyboard get() = keyboardMode == CompactKeyboard.Mode.FLOATING
    val oneHand get() = keyboardMode == CompactKeyboard.Mode.ONE_HAND

    internal fun applyKeyboardMode(mode: CompactKeyboard.Mode, side: CompactKeyboard.Side): Boolean {
        if (keyboardMode == mode && (!oneHand || handSide == side)) return false
        val wasFloating = tabletSmallKeyboard
        cancelFloatingGesture()
        floatingDragHandle.isPressed = false
        pendingResizeOrigin = null
        host.stripOverlay.dismiss()
        host.popup.dismissAll()
        host.loupe.dismiss()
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

    fun rememberLockedSize() {
        if (!sizeLocked || !tabletSmallKeyboard || awaitingLockedSize ||
            (floatingWidthDp > 0 && floatingKeysHeightDp > 0)) return
        awaitingLockedSize = true
        host.doOnPreDraw {
            awaitingLockedSize = false
            if (!sizeLocked || !tabletSmallKeyboard || !host.isShown || !windowManager.isMainKeyboard ||
                host.isDisposed || hostEditorInfo == null) return@doOnPreDraw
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
    val resizing get() = resize?.active == true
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

    fun prepareDispatch(event: MotionEvent) {
        // An edge key can disallow interception on DOWN. Only reclaim a real resize
        // drag, then let ViewGroup cancel the key. Middle-grip drags and taps stay intact.
        val pending = resize as? KeyboardResize.Floating
        if (pending != null && !pending.active) {
            if (event.pointerCount > 1) resize = null
            else if (event.actionMasked == MotionEvent.ACTION_MOVE &&
                pending.crossesSlop(event.rawX, event.rawY, touchSlopPx)) {
                host.requestDisallowInterceptTouchEvent(false)
            }
        }
    }

    val resizePending get() = resize != null
    fun cancelPreeditTap() { preeditTapArmed = false }

    fun onInterceptTouchEvent(event: MotionEvent): Boolean {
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
                host.rootView.getLocationOnScreen(location)
                val origin = IntArray(2)
                host.getLocationOnScreen(origin)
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
        return false
    }
    fun onTouchEvent(event: MotionEvent): Boolean {
        // 用户反馈 ②：preedit 行在部分布局里收不到子视图触摸，UP 时用屏幕坐标自己命中转发。
        if (preeditTapArmed && !resizing && event.actionMasked == MotionEvent.ACTION_UP) {
            preeditTapArmed = false
            if (preedit.ui.handleTap(event.rawX, event.rawY)) return true
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) preeditTapArmed = false
        val gesture = resize ?: return cursorTouchpad.onTouch(event)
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
        if (!gesture.acceptsPosition(event.actionMasked, event.pointerCount)) return
        val maxY = (height - liftInset).coerceAtLeast(0).toFloat()
        val minY = visiblePreeditHeight.toFloat().coerceIn(0f, maxY)
        val extras = (if (kawaiiBar.view.visibility == VISIBLE) kawaiiBar.view.height else 0) +
            floatingDragHandle.height + windowManager.additionalHeightPx
        val next = FloatingKeyboardPlacement.resize(gesture.bounds, gesture.edges,
            gesture.dx(event.rawX), gesture.dy(event.rawY), width.toFloat(), minY, maxY,
            FloatingLayoutProfiles.minimumWidthPx(width) { dp(it) }.toFloat(),
            (dp(FloatingLayoutProfiles.MIN_HEIGHT_DP) + extras).toFloat())
        if (next != gesture.latest) {
            val density = resources.displayMetrics.density
            floatingWidthDp = (next.width / density).roundToInt()
            floatingKeysHeightDp = ((next.height - extras) / density).roundToInt().coerceAtLeast(1)
            gesture.latest = next
            pendingResizeOrigin = FloatingKeyboardPlacement.Point(next.left, next.top)
            updateKeyboardSize()
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            endResize()
            val bounds = FloatingKeyboardPlacement.bounds(width, height, next.width.toInt(), next.height.toInt(),
                visiblePreeditHeight, liftInset)
            floatingPosition = bounds.position(next.left, next.top)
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
    fun cancelFloatingGesture() {
        heightGesture.cancel()
        val gesture = resize
        if (gesture?.active == true) rollbackResize(gesture) else resize = null
        if (floatingDragActive) {
            val time = android.os.SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(time, time, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { floatingDragHandle.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
        }
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        val next = floatingScope(newConfig)
        cancelFloatingGesture()
        pendingResizeOrigin = null
        if (profileScope != next) {
            loadFloatingProfile(next)
            handLayout = readHandLayout()
        }
        updateKeyboardSize()
    }
    fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (!keyboardViewReady || w <= 0 || h <= 0) return
        if (oldw != w) heightGesture.cancel()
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

    private fun floatingBounds() = org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement.bounds(
        width,height,keyboardView.width,keyboardView.height,
        if(preedit.ui.root.visibility==VISIBLE) preedit.ui.root.height else 0,liftInset)
    fun placeFloatingKeyboard() {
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

    val floatingDragHandle by lazy { drag.create(context, theme) }

    @Keep
    private val onKeyboardSizeChangeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        if (keyboardSizePrefs.any { it.key == key }) {
            updateKeyboardSize()
        }
    }

    fun updateSearchInset() {
        val safeEdge = if (service.isVivoGlobalSearch) dp(20) else 0
        if (searchInset != safeEdge) {
            searchInset = safeEdge
            updateKeyboardSize()
        }
    }

    fun observeSize() {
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
    }

    fun observePlacement() {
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
        host.keyboardPrefs.registerOnChangeListener(onKeyboardSizeChangeListener)
        org.fcitx.fcitx5.android.input.candidates.CandidatePinyin.prepare()
        keyboardHeightScalePrefs.registerOnSharedPreferenceChangeListener(
            onKeyboardHeightScaleChangeListener
        )
        host.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> placeFloatingKeyboard() }
        keyboardView.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> placeFloatingKeyboard() }
        preedit.ui.root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (tabletSmallKeyboard && bottom - top != oldBottom - oldTop) updateKeyboardSize()
            else placeFloatingKeyboard()
        }
    }

    fun cancelOnDetach() {
        cancelFloatingGesture()
        floatingDragHandle.isPressed = false
        resize = null
    }

    fun stopObserving() {
        host.keyboardPrefs.unregisterOnChangeListener(onKeyboardSizeChangeListener)
        keyboardHeightScalePrefs.unregisterOnSharedPreferenceChangeListener(
            onKeyboardHeightScaleChangeListener
        )
    }

    fun hideTopBar() = windowManager.hideOrdinaryBar ||
        (!tabletSmallKeyboard && bottomPaddingSpace.shortcutsVisible && !preedit.awaitingTypedKeys &&
            kawaiiBar.collapseForLift(windowManager.isMainKeyboard))

    fun updateKeyboardSize() {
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

    fun onApplyWindowInsets(insets: WindowInsets, bottomInset: Int): WindowInsets {
        val oldSafeBottom = floatingSafeBottom
        floatingSafeBottom=bottomInset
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
}
