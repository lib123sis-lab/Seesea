/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.annotation.CallSuper
import androidx.annotation.DrawableRes
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.allViews
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.candidates.KeyTouchEvidence
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyDefaults
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.input.G61MeasureProbe
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.GestureType
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.OnGestureListener
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.rightToLeftOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import timber.log.Timber
import kotlin.math.absoluteValue

abstract class BaseKeyboard(
    context: Context,
    protected val theme: Theme,
    private val keyLayout: List<List<KeyDef>>,
    private val customLayout: String? = null,
    private val editingKeys: Boolean = false
) : ConstraintLayout(context) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!BuildConfig.DEBUG || !G61MeasureProbe.active) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val wall = G61MeasureProbe.wall()
        val cpu = G61MeasureProbe.cpu()
        try { super.onMeasure(widthMeasureSpec, heightMeasureSpec) } finally {
            G61MeasureProbe.baseEnd(wall, cpu)
        }
    }

    private class KeyRow(context: Context, private val index: Int) : ConstraintLayout(context) {
        private var deferredMeasure = false
        private var useDirectLayout = false
        private var directMeasurementEnabled = true
        private var fractions = FloatArray(0)
        private var edges = IntArray(0)
        private var starts = IntArray(0)
        private var ends = IntArray(0)
        private var splitLayout = false
        var split = false
        var spaceIndex = -1

        private fun measureSplit(width: Int, heightSpec: Int): Boolean {
            if (childCount < 2 || width <= 0) return false
            if (starts.size != childCount) {
                starts = IntArray(childCount)
                ends = IntArray(childCount)
            }
            if (fractions.size != childCount) {
                fractions = FloatArray(childCount)
                edges = IntArray(childCount + 1)
            }
            for (i in 0 until childCount) {
                val key = getChildAt(i)
                fractions[i] = if (key.visibility == GONE) -1f
                    else (key.layoutParams as LayoutParams).matchConstraintPercentWidth
            }
            val inset = (layoutParams as? MarginLayoutParams)?.marginStart?.coerceAtLeast(0) ?: 0
            if (!SplitRowGeometry.place(width, inset, resources.displayMetrics.density,
                    fractions, spaceIndex, starts, ends)) return false
            for (i in 0 until childCount) {
                val key = getChildAt(i)
                if (key.visibility != GONE)
                    key.measure(MeasureSpec.makeMeasureSpec(ends[i] - starts[i], MeasureSpec.EXACTLY), heightSpec)
            }
            setMeasuredDimension(width, MeasureSpec.getSize(heightSpec))
            return true
        }


        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (!BuildConfig.DEBUG || !G61MeasureProbe.active) {
                measureRow(widthMeasureSpec, heightMeasureSpec)
                return
            }
            val wall = G61MeasureProbe.wall()
            val cpu = G61MeasureProbe.cpu()
            measureRow(widthMeasureSpec, heightMeasureSpec)
            G61MeasureProbe.rowEnd(
                index, widthMeasureSpec, heightMeasureSpec, measuredWidth, measuredHeight, wall, cpu
            )
        }

        private fun measureRow(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (widthMeasureSpec == MeasureSpec.EXACTLY &&
                MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
            ) {
                deferredMeasure = true
                useDirectLayout = false
                setMeasuredDimension(0, MeasureSpec.getSize(heightMeasureSpec))
                return
            }
            val restoreConstraints = deferredMeasure || useDirectLayout || splitLayout
            deferredMeasure = false
            splitLayout = split && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
                MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
                measureSplit(MeasureSpec.getSize(widthMeasureSpec), heightMeasureSpec)
            if (splitLayout) {
                useDirectLayout = false
                return
            }
            useDirectLayout = directMeasurementEnabled &&
                MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
                MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
                measurePackedRow(MeasureSpec.getSize(widthMeasureSpec), heightMeasureSpec)
            if (useDirectLayout) return
            if (restoreConstraints) {
                // A deferred or direct measure can leave the ConstraintLayout graph stale.
                forceLayout()
                for (i in 0 until childCount) getChildAt(i).forceLayout()
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        private fun measurePackedRow(width: Int, heightMeasureSpec: Int): Boolean {
            if (MeasureSpec.getSize(heightMeasureSpec) <= 0 ||
                paddingLeft != 0 || paddingRight != 0 || paddingTop != 0 || paddingBottom != 0
            ) return false
            if (fractions.size != childCount) {
                fractions = FloatArray(childCount)
                edges = IntArray(childCount + 1)
            }
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child !is KeyView || child.visibility != View.VISIBLE) return false
                val p = child.layoutParams as LayoutParams
                if (p.width != 0 || p.height != 0 || p.dimensionRatio != null ||
                    p.leftMargin != 0 || p.rightMargin != 0 || p.topMargin != 0 || p.bottomMargin != 0 ||
                    p.matchConstraintMinWidth != 0 || p.matchConstraintMaxWidth != 0 ||
                    p.matchConstraintMinHeight != 0 || p.matchConstraintMaxHeight != 0 ||
                    p.matchConstraintDefaultHeight != LayoutParams.MATCH_CONSTRAINT_SPREAD ||
                    p.horizontalWeight != -1f || p.horizontalBias != 0.5f ||
                    p.startToStart != LayoutParams.UNSET || p.startToEnd != LayoutParams.UNSET ||
                    p.endToStart != LayoutParams.UNSET || p.endToEnd != LayoutParams.UNSET ||
                    p.topToTop != LayoutParams.PARENT_ID || p.bottomToBottom != LayoutParams.PARENT_ID ||
                    (i == 0 && (p.leftToLeft != LayoutParams.PARENT_ID ||
                        p.horizontalChainStyle != LayoutParams.CHAIN_PACKED)) ||
                    (i > 0 && p.leftToRight != getChildAt(i - 1).id) ||
                    (i == childCount - 1 && p.rightToRight != LayoutParams.PARENT_ID) ||
                    (i < childCount - 1 && p.rightToLeft != getChildAt(i + 1).id)
                ) return false
                fractions[i] = p.matchConstraintPercentWidth
            }
            if (!KeyRowEdges.calculate(width, fractions, edges)) return false
            for (i in 0 until childCount) {
                val keyWidth = edges[i + 1] - edges[i]
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(keyWidth, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
            setMeasuredDimension(width, MeasureSpec.getSize(heightMeasureSpec))
            return true
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            if (deferredMeasure && left == right) return
            if (splitLayout) {
                for (i in 0 until childCount) getChildAt(i).layout(starts[i], 0, ends[i], bottom - top)
            } else if (useDirectLayout) {
                for (i in 0 until childCount) getChildAt(i).layout(edges[i], 0, edges[i + 1], bottom - top)
            } else {
                super.onLayout(changed, left, top, right, bottom)
            }
        }
    }

    var keyActionListener: KeyActionListener? = null

    private val prefs = AppPrefs.getInstance()

    private val popupOnKeyPress by prefs.keyboard.popupOnKeyPress
    private val expandKeypressArea by prefs.keyboard.expandKeypressArea
    private val swipeSymbolDirection by prefs.keyboard.swipeSymbolDirection

    private val vivoKeypressWorkaround by prefs.advanced.vivoKeypressWorkaround

    private val hapticOnRepeat by prefs.keyboard.hapticOnRepeat

    var popupActionListener: PopupActionListener? = null

    private val selectionSwipeThreshold = dp(CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP)
    private val inputSwipeThreshold = dp(36f)

    // a rather large threshold effectively disables swipe of the direction
    private val disabledSwipeThreshold = dp(800f)

    protected val keyRows: List<ConstraintLayout>

    /** 底排顶边相对于键盘的纵坐标，也是上方手写区的高度。 */
    internal val bottomRowTop: Int
        get() = keyRows.lastOrNull()?.top ?: 0

    /**
     * 当前生效的密度档。默认 [KeyboardDensityPolicy.REGULAR]，即「不做任何改动」的历史行为；
     * 由 [KeyboardWindow] 在窗口尺寸/方向变化时通过 [applyDensity] 推进。
     */
    var appliedDensity: Density = KeyboardDensityPolicy.REGULAR
        private set

    /** 首次缩字前记下的主题字号（px），保证来回切档不会累积误差。 */
    private val baseTextSizesPx = hashMapOf<AutoScaleTextView, Float>()
    private var appliedLabelScale = 1f

    /**
     * HashMap of [PointerId (Int)][MotionEvent.getPointerId] to [KeyView]
     */
    private val touchTarget = hashMapOf<Int, View>()
    private val typingKeys = mutableMapOf<KeyView, Char>()
    private val typingOrder = TypingPressOrder()

    /** A tap on a candidate or toolbar also ends an active keyboard tap sequence. */
    internal fun flushPendingTaps() = typingOrder.beforeDown(this)

    private val expireTouches = Runnable { KeyTouchEvidence.clear() }
    internal var touchSession: (() -> Long?)? = null
        set(value) {
            field = value
            if (value == null) {
                typingOrder.clear()
                removeCallbacks(expireTouches)
                KeyTouchEvidence.clear()
            }
        }

    private fun observeTap(key: KeyView, value: Char, x: Float, y: Float) {
        val session = touchSession?.invoke() ?: return KeyTouchEvidence.clear()
        val row = key.parent as? View ?: return
        val scores = mutableMapOf<Char, Int>()
        for ((other, letter) in typingKeys) {
            if (other === key || !other.isShown || !other.isEnabled) continue
            val otherRow = other.parent as? View ?: continue
            val score = KeyTouchEvidence.score(x, y, key.width.toFloat(), key.height.toFloat(),
                otherRow.x + other.x - row.x - key.x, otherRow.y + other.y - row.y - key.y,
                other.width.toFloat(), other.height.toFloat())
            if (score > 0) scores[letter] = maxOf(score, scores[letter] ?: 0)
        }
        KeyTouchEvidence.record(session, value, scores)
        removeCallbacks(expireTouches)
        postDelayed(expireTouches, KeyTouchEvidence.TTL_MS)
    }

    init {
        isMotionEventSplittingEnabled = true
        keyRows = keyLayout.mapIndexed { rowIndex, row ->
            val keyViews = row.map(::createKeyView)
            KeyRow(context, rowIndex).apply {
                var totalWidth = 0f
                keyViews.forEachIndexed { index, view ->
                    add(view, lParams {
                        centerVertically()
                        if (index == 0) {
                            leftOfParent()
                            horizontalChainStyle = LayoutParams.CHAIN_PACKED
                        } else {
                            leftToRightOf(keyViews[index - 1])
                        }
                        if (index == keyViews.size - 1) {
                            rightOfParent()
                            // for RTL
                            horizontalChainStyle = LayoutParams.CHAIN_PACKED
                        } else {
                            rightToLeftOf(keyViews[index + 1])
                        }
                        val def = row[index]
                        matchConstraintPercentWidth = def.appearance.percentWidth
                    })
                    row[index].appearance.percentWidth.let {
                        // 0f means fill remaining space, thus does not need expanding
                        totalWidth += if (it != 0f) it else 1f
                    }
                }
                if (expandKeypressArea && totalWidth < 1f) {
                    val free = (1f - totalWidth) / 2f
                    keyViews.first().apply {
                        updateLayoutParams<LayoutParams> {
                            matchConstraintPercentWidth += free
                        }
                        layoutMarginLeft = free / (row.first().appearance.percentWidth + free)
                    }
                    keyViews.last().apply {
                        updateLayoutParams<LayoutParams> {
                            matchConstraintPercentWidth += free
                        }
                        layoutMarginRight = free / (row.last().appearance.percentWidth + free)
                    }
                }
            }
        }
        keyRows.forEachIndexed { index, row ->
            add(row, lParams {
                if (index == 0) topOfParent()
                else below(keyRows[index - 1])
                if (index == keyRows.size - 1) bottomOfParent()
                else above(keyRows[index + 1])
                centerHorizontally()
            })
        }
    }

    private var stopLayoutObservation: (() -> Unit)? = null
    private var secondSpace: TextKeyView? = null
    private var spaceWatcher: android.text.TextWatcher? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        stopLayoutObservation = if (editingKeys) CompactKeyboard.observe(::updateSplit)
            else CompactKeyboard.observeSplit(::updateSplit)
        updateSplit()
    }

    override fun onDetachedFromWindow() {
        stopLayoutObservation?.invoke()
        stopLayoutObservation = null
        super.onDetachedFromWindow()
    }

    protected open fun bindSecondSpace(view: TextKeyView) = Unit

    private fun updateSplit() {
        val split = if (editingKeys) CompactKeyboard.mode() == CompactKeyboard.Mode.HANDED
            else CompactKeyboard.splitActive
        keyRows.forEachIndexed { index, layout ->
            val row = layout as KeyRow
            if (row.split == split) return@forEachIndexed
            row.split = split
            val slot = keyLayout[index].indexOfFirst { it is SpaceKey }
            if (slot >= 0) {
                val first = row.getChildAt(slot) as TextKeyView
                if (split) {
                    // Append so original child indices and custom bindings remain stable.
                    val other = createKeyView(keyLayout[index][slot]) as TextKeyView
                    other.id = org.fcitx.fcitx5.android.R.id.button_space_right
                    other.mainText.text = first.mainText.text
                    other.contentDescription = first.contentDescription
                    spaceWatcher = first.mainText.doAfterTextChanged {
                        other.mainText.text = it?.toString().orEmpty()
                        other.contentDescription = first.contentDescription
                    }
                    secondSpace = other
                    row.spaceIndex = slot
                    row.addView(other, LayoutParams(0, 0))
                    if (editingKeys) bindSecondSpace(other)
                } else {
                    spaceWatcher?.let { first.mainText.removeTextChangedListener(it) }
                    spaceWatcher = null
                    secondSpace?.let { row.removeView(it) }
                    secondSpace = null
                    row.spaceIndex = -1
                }
            }
            row.forceLayout()
            row.requestLayout()
        }
    }

    private fun createKeyView(def: KeyDef): KeyView {
        val keyRef = customLayout?.let { layout ->
            KeyCustomizer.keyId(def, layout)?.let { KeyRef(layout, it) }
        }
        val changes = keyRef?.let { KeyBindings.forKey(context, it) }.orEmpty()
        // Keep the native key and its measurement even when the user replaces a tap action.
        val appearance = def.appearance
        return when (appearance) {
            is KeyDef.Appearance.AltText -> AltTextKeyView(context, theme, appearance)
            is KeyDef.Appearance.ImageText -> ImageTextKeyView(context, theme, appearance)
            is KeyDef.Appearance.Text -> TextKeyView(context, theme, appearance)
            is KeyDef.Appearance.Image -> ImageKeyView(context, theme, appearance)
        }.apply {
            if (keyRef != null && changes.isNotEmpty()) bindShortcutDisplay(keyRef, changes)
            typingOrder = this@BaseKeyboard.typingOrder
            soundEffect = when (def) {
                is SpaceKey -> InputFeedbacks.SoundEffect.SpaceBar
                is MiniSpaceKey -> InputFeedbacks.SoundEffect.SpaceBar
                is BackspaceKey -> InputFeedbacks.SoundEffect.Delete
                is ReturnKey -> InputFeedbacks.SoundEffect.Return
                else -> InputFeedbacks.SoundEffect.Standard
            }
            if (def is BackspaceKey) {
                installDeleteDrag { onAction(it) }
            }
            val fullSpace = id == org.fcitx.fcitx5.android.R.id.button_space &&
                (keyRef == null || KeyDefaults.fullSpace(keyRef))
            if (fullSpace || id == org.fcitx.fcitx5.android.R.id.button_mini_space) {
                val voiceThreshold = dp(CursorDragPolicy.VOICE_SWIPE_DP)
                var originX = 0f
                var originY = 0f
                swipeEnabled = true
                swipeRepeatEnabled = true
                swipeThresholdX = if (fullSpace) selectionSwipeThreshold else disabledSwipeThreshold
                swipeThresholdY = voiceThreshold
                onGestureListener = OnGestureListener { _, event ->
                    val dx = event.x - originX
                    val dy = event.y - originY
                    when (event.type) {
                        GestureType.Down -> {
                            originX = event.x
                            originY = event.y
                            false
                        }
                        GestureType.Move -> {
                            if (CursorDragPolicy.voiceEligible(dx, dy, voiceThreshold,
                                    event.consumed, longPressTriggered)) {
                                armSpaceVoice { onAction(KeyAction.VoiceAction) }
                                return@OnGestureListener false
                            }
                            cancelSpaceVoice()
                            // CursorTouchpad usually owns horizontal drags. Never emit
                            // fallback arrow keys for incidental drift during a flick.
                            if (!fullSpace || event.countX == 0 || dx.absoluteValue <= dy.absoluteValue) false
                            else {
                                val key = if (event.countX < 0) FcitxKeyMapping.FcitxKey_Left
                                    else FcitxKeyMapping.FcitxKey_Right
                                repeat(event.countX.absoluteValue) {
                                    onAction(KeyAction.SymAction(KeySym(key)))
                                }
                                true
                            }
                        }
                        GestureType.Up -> {
                            cancelSpaceVoice()
                            val voice = CursorDragPolicy.voiceEligible(dx, dy, voiceThreshold,
                                event.consumed, longPressTriggered)
                            if (voice) onAction(KeyAction.VoiceAction)
                            voice
                        }
                        GestureType.Cancel -> false
                    }
                }
            }
            installKeyBehaviors(this, def, changes)
            if (!editingKeys && keyRef != null) applyKeyMode(KeyBindings.handleMode(context, keyRef))
        }
    }

    /** Reuse the live view and native definition. Caps, punctuation and density belong to the layout. */
    internal fun refreshLetterBindings(changed: Set<KeyRef>): Boolean {
        val layout = customLayout ?: return true
        val pending = changed.filterTo(mutableSetOf()) { it.layout == layout }
        if (pending.isEmpty()) return true
        // An UP must never be delivered to a different action than the corresponding DOWN.
        if (touchInProgress && isAttachedToWindow) return false
        for ((row, definitions) in keyLayout.withIndex()) {
            for ((column, def) in definitions.withIndex()) {
                if (def !is AlphabetKey) continue
                val key = KeyRef(layout, KeyCustomizer.keyId(def, layout) ?: continue)
                if (!pending.remove(key)) continue
                val view = keyRows[row].getChildAt(column) as? AltTextKeyView ?: return false
                val changes = KeyBindings.forKey(context, key)
                // Complete a pending tap on this letter using its previous listener.
                typingOrder.beforeNonTap(view)
                // AlphabetKey always installs a native press, swipe and popup. Break the old
                // gesture chain before reinstalling those listeners and any new overrides.
                view.bindings = null
                view.onGestureListener = null
                view.onDoubleTapListener = null
                view.doubleTapEnabled = false
                view.deferClickForDoubleTap = false
                view.setOnLongClickListener(null)
                installKeyBehaviors(view, def, changes)
                view.bindShortcutDisplay(key, changes)
                if (!editingKeys) view.applyKeyMode(KeyBindings.handleMode(context, key))
                if (pending.isEmpty()) return true
            }
        }
        return false
    }

    private fun installKeyBehaviors(key: KeyView, def: KeyDef, changes: Map<KeyGesture, KeyBinding>) {
        with(key) {
            def.behaviors.forEach {
                when (it) {
                    is KeyDef.Behavior.Press -> {
                        val code = when (val action = it.action) {
                            is KeyAction.FcitxKeyAction -> action.act.singleOrNull()?.lowercaseChar()
                                ?.takeIf { letter -> letter in 'a'..'z' }
                            is KeyAction.NineKeyAction -> action.key.takeIf { digit -> digit in '2'..'9' }
                            else -> null
                        }
                        // A quick space, punctuation or backspace tap must not overtake the final letter.
                        if (code != null || it.action is KeyAction.FcitxKeyAction || def is SpaceKey || def is BackspaceKey) {
                            orderedTap = true
                        }
                        if (code != null || def is AlphabetKey) acceptRepeatedKey = true
                        if (code != null) {
                            typingKeys[this] = code
                            onPlainTap = { x, y -> observeTap(this, code, x, y) }
                        } else onPlainTap = { _, _ -> KeyTouchEvidence.clear() }
                        setOnClickListener { _ ->
                            onAction(it.action)
                        }
                    }
                    is KeyDef.Behavior.LongPress -> {
                        setOnLongClickListener { _ ->
                            onAction(it.action)
                            true
                        }
                    }
                    is KeyDef.Behavior.Repeat -> {
                        repeatEnabled = true
                        val pulse = RepeatPulse()
                        onRepeatListener = { view, heldMs ->
                            // G35: after ~900 ms the repeat switches from deleting one character
                            // to deleting one word (same cadence, more text per step).
                            if (def is BackspaceKey && BackspaceRepeatCurve.countsWords(heldMs)) {
                                onAction(KeyAction.DeleteBackwardWordAction)
                            } else {
                                onAction(it.action)
                            }
                            if (hapticOnRepeat && pulse.allow(android.os.SystemClock.uptimeMillis())) {
                                InputFeedbacks.hapticFeedback(view)
                            }
                        }
                    }
                    is KeyDef.Behavior.Swipe -> {
                        swipeEnabled = true
                        swipeThresholdX = disabledSwipeThreshold
                        swipeThresholdY = inputSwipeThreshold
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            when (event.type) {
                                GestureType.Up -> {
                                    if (!event.consumed && swipeSymbolDirection.checkY(event.totalY)) {
                                        onAction(it.action)
                                        true
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Behavior.DoubleTap -> {
                        doubleTapEnabled = true
                        deferClickForDoubleTap = it.deferSingleClick
                        onDoubleTapListener = { _ ->
                            onAction(it.action)
                        }
                    }
                }
            }
            def.popup?.forEach {
                when (it) {
                    // TODO: gesture processing middleware
                    is KeyDef.Popup.Menu -> {
                        setOnLongClickListener { view ->
                            view as KeyView
                            onPopupAction(PopupAction.ShowMenuAction(view.id, it, view.bounds))
                            // do not consume this LongClick gesture
                            false
                        }
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        swipeEnabled = true
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            when (event.type) {
                                GestureType.Move -> {
                                    onPopupChangeFocus(view, event.x, event.y)
                                }
                                GestureType.Up -> {
                                    onPopupTrigger(view.id)
                                }
                                GestureType.Cancel -> {
                                    onPopupAction(PopupAction.DismissAction(view.id)); false
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.Keyboard -> {
                        setOnLongClickListener { view ->
                            view as KeyView
                            onPopupAction(PopupAction.ShowKeyboardAction(view.id, it, view.bounds))
                            // do not consume this LongClick gesture
                            false
                        }
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        swipeEnabled = true
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            when (event.type) {
                                GestureType.Move -> {
                                    onPopupChangeFocus(view, event.x, event.y)
                                }
                                GestureType.Up -> {
                                    onPopupTrigger(view.id)
                                }
                                GestureType.Cancel -> {
                                    onPopupAction(PopupAction.DismissAction(view.id)); false
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.AltPreview -> {
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            if (popupOnKeyPress) {
                                when (event.type) {
                                    GestureType.Down -> onPopupAction(
                                        PopupAction.PreviewAction(view.id, it.content, view.bounds)
                                    )
                                    GestureType.Move -> {
                                        val triggered = swipeSymbolDirection.checkY(event.totalY)
                                        val text = if (triggered) it.alternative else it.content
                                        onPopupAction(
                                            PopupAction.PreviewUpdateAction(view.id, text)
                                        )
                                    }
                                    GestureType.Up, GestureType.Cancel -> {
                                        onPopupAction(PopupAction.DismissAction(view.id))
                                    }
                                }
                            }
                            // never consume gesture in preview popup
                            oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.Preview -> {
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            if (popupOnKeyPress) {
                                when (event.type) {
                                    GestureType.Down -> onPopupAction(
                                        PopupAction.PreviewAction(view.id, it.content, view.bounds)
                                    )
                                    GestureType.Up, GestureType.Cancel -> {
                                        onPopupAction(PopupAction.DismissAction(view.id))
                                    }
                                    else -> {}
                                }
                            }
                            // never consume gesture in preview popup
                            oldOnGestureListener.onGesture(view, event)
                        }
                    }
                }
            }
            if (changes.isNotEmpty()) {
                KeyTouchBindings(this, def, changes, { onAction(it) }, { onPopupAction(it) },
                    fromPopup = { onAction(it, KeyActionListener.Source.Popup) }).install()
            }
        }
    }

    /** Callers supply local keyboard coordinates, as Android does for dispatchTouchEvent. */
    internal fun handwritingKeyAt(x: Float, y: Float): KeyView? =
        (findTargetChild(x, y) as? KeyView)?.takeIf { it.isEnabled && it.isShown }

    internal fun handwritingTapTarget(x: Float, y: Float): View? =
        handwritingKeyAt(x, y)?.takeIf {
            it.id == org.fcitx.fcitx5.android.R.id.button_backspace || it.parent === keyRows.lastOrNull()
        }

    private fun findTargetChild(x: Float, y: Float): View? {
        // Ignore unmeasured keyboard and touches outside the current resized bounds.
        if (!x.isFinite() || x < 0f || x >= width || y < 0f || y >= height) return null
        // Non-key overlays (for example the nine-key side column) are direct children outside the
        // key rows; let them receive the touch instead of dropping it.
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child is KeyRow || child.visibility != VISIBLE) continue
            if (child.containsLocalPoint(x, y)) return child
        }
        val rowIndex = KeyboardHitTest.rowAt(y, height, keyRows.size)
        val row = keyRows.getOrNull(rowIndex) ?: return null
        // The parent has already inverted the deck transform. Keep hit tests in the
        // same coordinate space, including the expanded tap area on the end keys.
        val hitRow = if (row.containsLocalPoint(x, y)) row
            else keyRows.firstOrNull { it.containsLocalPoint(x, y) } ?: return null
        val rowX = x - hitRow.x
        val rowY = y - hitRow.y
        for (i in 0 until hitRow.childCount) {
            val key = hitRow.getChildAt(i)
            if (key is KeyView && key.visibility == VISIBLE && key.containsLocalPoint(rowX, rowY)) return key
        }
        return null
    }

    private fun View.containsLocalPoint(px: Float, py: Float): Boolean =
        px >= x && px < x + width && py >= y && py < y + height

    private fun transformMotionEventToChild(
        child: View,
        event: MotionEvent,
        action: Int,
        pointerIndex: Int
    ): MotionEvent {
        // Side columns are direct children. Deliver their own coordinates and pointer
        // action, just as for keys nested inside a row.
        val row = child.parent as? KeyRow
        val childX = event.getX(pointerIndex) - (row?.x ?: 0f) - child.x
        val childY = event.getY(pointerIndex) - (row?.y ?: 0f) - child.y
        return MotionEvent.obtain(
            event.downTime, event.eventTime, action,
            childX, childY, event.getPressure(pointerIndex), event.getSize(pointerIndex),
            event.metaState, event.xPrecision, event.yPrecision,
            event.deviceId, event.edgeFlags
        )
    }

    private var touchInProgress = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchInProgress = true
                typingOrder.startGesture()
            }
            MotionEvent.ACTION_UP -> touchInProgress = false
            MotionEvent.ACTION_CANCEL -> {
                touchInProgress = false
                typingOrder.clear()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        // intercept ACTION_DOWN and all following events will go to parent's onTouchEvent
        return if (vivoKeypressWorkaround && ev.actionMasked == MotionEvent.ACTION_DOWN) true
        else super.onInterceptTouchEvent(ev)
    }

    private fun dispatchPointer(target: View, event: MotionEvent, action: Int, index: Int) {
        val single = transformMotionEventToChild(target, event, action, index)
        try {
            target.dispatchTouchEvent(single)
        } finally {
            single.recycle()
        }
    }

    private fun cancelPointers(event: MotionEvent) {
        for ((id, target) in touchTarget) {
            // A parent can synthesize CANCEL with only the primary pointer still present.
            dispatchPointer(target, event, MotionEvent.ACTION_CANCEL, event.findPointerIndex(id).coerceAtLeast(0))
        }
        touchTarget.clear()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!vivoKeypressWorkaround) return super.onTouchEvent(event)
        val i = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN && touchTarget.isNotEmpty()) cancelPointers(event)
                val target = findTargetChild(event.getX(i), event.getY(i))
                    ?: return event.actionMasked == MotionEvent.ACTION_POINTER_DOWN
                // A key view owns one gesture. Finish a repeated letter before reusing the view,
                // while ignoring extra fingers on held function keys.
                if (touchTarget.containsValue(target)) {
                    if (target !is KeyView || target !in typingKeys || target.gestureLocked) return true
                    val old = touchTarget.entries.first { it.value === target }.key
                    val index = event.findPointerIndex(old)
                    if (index < 0) return true
                    touchTarget.remove(old)
                    dispatchPointer(target, event, MotionEvent.ACTION_UP, index)
                }
                touchTarget[event.getPointerId(i)] = target
                dispatchPointer(target, event, MotionEvent.ACTION_DOWN, i)
            }
            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.pointerCount) {
                    val target = touchTarget[event.getPointerId(index)] ?: continue
                    dispatchPointer(target, event, MotionEvent.ACTION_MOVE, index)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val target = touchTarget.remove(event.getPointerId(i)) ?: return true
                dispatchPointer(target, event, MotionEvent.ACTION_UP, i)
            }
            MotionEvent.ACTION_CANCEL -> cancelPointers(event)
            else -> return super.onTouchEvent(event)
        }
        return true
    }


    @CallSuper
    protected open fun onAction(
        action: KeyAction,
        source: KeyActionListener.Source = KeyActionListener.Source.Keyboard
    ) {
        val listener = keyActionListener ?: return
        if (BuildConfig.DEBUG) {
            NineKeyPerf.timedMicros("keyboard.dispatch") { listener.onKeyAction(action, source) }
        } else listener.onKeyAction(action, source)
    }

    @CallSuper
    protected open fun onPopupAction(action: PopupAction) {
        popupActionListener?.onPopupAction(action)
    }

    private fun onPopupChangeFocus(view: KeyView, x: Float, y: Float): Boolean {
        val changeFocusAction = view.popupFocus(x, y)
        popupActionListener?.onPopupAction(changeFocusAction)
        return changeFocusAction.outResult
    }

    private fun onPopupTrigger(viewId: Int): Boolean {
        val triggerAction = PopupAction.TriggerAction(viewId)
        // ask popup keyboard whether there's a pending KeyAction
        onPopupAction(triggerAction)
        val action = triggerAction.outAction ?: return false
        onAction(action, KeyActionListener.Source.Popup)
        onPopupAction(PopupAction.DismissAction(viewId))
        return true
    }

    /**
     * 应用 G26 密度档带来的键面自适应。
     *
     * 只做两件**不会改变正常全屏键盘**的事：
     * 1. 压缩档让相邻键行做最多 1–2dp 的纵向重叠，把高度还给按键；
     * 2. 压缩档把键面字面收到 0.92 / 0.85。
     *
     * 键盘本体的高度、候选条高度都由 `InputView` 决定，不在本类的职责范围内；[density] 只影响
     * 键行内部。REGULAR 时本方法直接返回，布局与历史版本逐像素一致。
     */
    fun applyDensity(density: Density) {
        if (density == appliedDensity) return
        appliedDensity = density
        val overlapPx = dp(KeyboardDensityPolicy.rowOverlapDp(density)).toInt()
        keyRows.forEachIndexed { index, row ->
            row.updateLayoutParams<LayoutParams> {
                topMargin = if (index == 0) 0 else -overlapPx
            }
        }
        applyKeyLabelScale(KeyboardDensityPolicy.keyLabelScale(density))
    }

    private fun applyKeyLabelScale(scale: Float) {
        if (scale == appliedLabelScale) return
        appliedLabelScale = scale
        keyRows.forEach { row ->
            row.allViews.forEach { view ->
                if (view is AutoScaleTextView) {
                    val base = baseTextSizesPx.getOrPut(view) { view.textSize }
                    view.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * scale)
                }
            }
        }
    }

    open fun onAttach() {
        // do nothing by default
    }

    open fun onReturnDrawableUpdate(@DrawableRes returnDrawable: Int) {
        // do nothing by default
    }

    open fun onPunctuationUpdate(mapping: Map<String, String>) {
        // do nothing by default
    }

    open fun onInputMethodUpdate(ime: InputMethodEntry) {
        // do nothing by default
    }

    /**
     * The engine preedit changed. Keyboards that keep their own composition state (nine-key
     * digit runs) can mirror it here instead of guessing from key events alone.
     */
    open fun onPreeditUpdate(text: CharSequence) {
        // do nothing by default
    }

    open fun onDetach() {
        // do nothing by default
    }

    /**
     * Called when the engine preedit becomes empty (commit, reset or a fresh input session).
     * Keyboards that mirror their own state next to the composition should drop it here.
     */
    open fun onCompositionCleared() {
        // do nothing by default
    }

    /**
     * Called when a new editor starts receiving input. Unlike [onCompositionCleared] this is a
     * hard session boundary: whatever a keyboard buffered for the previous editor is gone.
     */
    open fun onInputSessionStarted() {
        // do nothing by default
    }

}
