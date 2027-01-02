// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.roundToInt
import android.widget.FrameLayout
import android.widget.ImageButton
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.input.bar.ControlGestures
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboardPicker
import splitties.dimensions.dp

internal object LiftGesture {
    fun target(initialPx: Int, deltaPx: Float, slop: Int, dragging: Boolean, density: Float, limit: Int): Int? {
        if (!dragging && kotlin.math.abs(deltaPx) < slop) return null
        val value = ((initialPx + deltaPx) / density).roundToInt()
        return if (value <= 16) 0 else value.coerceIn(20, limit)
    }
}

internal class LiftBar(
    private val service: FcitxInputMethodService,
    private val theme: Theme,
    private val resize: () -> Unit,
    private val runTool: (String) -> Unit,
    private val controls: ControlGestures
) : FrameLayout(service) {
    private val store = ToolbarPreferences.preferences(context)
    private val inputTools = InputToolPreferences.preferences(context)
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key.startsWith("lift-")) {
            refresh()
            resize()
        } else if (key == TypingPreferences.HANDWRITING_ON_KEYBOARD) {
            refresh()
        }
    }
    private val gripKey = KeyRef("bar", "liftHandle")
    internal val grip: FrameLayout
    private val indicator = View(context).apply { isDuplicateParentStateEnabled = true }
    private val leftKey = KeyRef("bar", "liftL")
    private val rightKey = KeyRef("bar", "liftR")
    private val left = shortcut(Gravity.LEFT, theme)
    private val right = shortcut(Gravity.RIGHT, theme)
    private var preview: Int? = null
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val limit get() = ToolbarLayout.liftLimit(landscape)

    private fun save(value: Int) {
        preview = null
        store.edit().putInt(if (landscape) LiftTools.LANDSCAPE else LiftTools.PORTRAIT, value).apply()
        resize()
    }

    init {
        val slop = (ViewConfiguration.get(context).scaledTouchSlop / 2).coerceAtLeast(1)
        grip = object : FrameLayout(context) {
            private var origin = 0f
            private var initial = 0
            private var horizontal = false

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(dp(120), MeasureSpec.getSize(widthMeasureSpec))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            }

            private fun target(event: MotionEvent): Int? {
                return LiftGesture.target(initial, origin - event.rawY, slop, preview != null,
                    resources.displayMetrics.density, limit)
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (!isEnabled && event.actionMasked != MotionEvent.ACTION_CANCEL) return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        preview = null
                        isPressed = true
                        origin = event.rawY
                        initial = this@LiftBar.height
                        horizontal = landscape
                        parent.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val value = target(event) ?: return true
                        if (preview != value) {
                            preview = value
                            resize()
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isPressed = false
                        val value = if (event.actionMasked == MotionEvent.ACTION_UP) target(event) else preview
                        preview = null
                        if (event.actionMasked == MotionEvent.ACTION_UP && horizontal == landscape && value != null)
                            save(value)
                        else if (value != null) resize()
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                return true
            }

            override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(info)
                if (!isEnabled) return
                info.isScrollable = true
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            }

            override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
                if (!isEnabled) return false
                val next = when (action) {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> maxOf(16, requestedDp()) + 4
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> requestedDp() - 4
                    else -> return super.performAccessibilityAction(action, arguments)
                }
                save(if (next <= 16) 0 else minOf(next, limit))
                return true
            }
        }
        grip.contentDescription = context.getString(R.string.lift_title)
        controls.bindHandle(grip, gripKey, slop)
        refreshHandle()
        theme.bind(indicator) { view, palette ->
            view.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
                    intArrayOf(palette.barInk, androidx.core.graphics.ColorUtils.setAlphaComponent(palette.barInk, 110))))
            }
        }
        grip.addView(indicator, LayoutParams(dp(40), dp(4), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(6)
        })
        // Keep a clear 12 + 54 dp lane for each shortcut even on narrow screens.
        addView(grip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER).apply {
            leftMargin = dp(66)
            rightMargin = dp(66)
        })
        theme.bind(this) { bar, _ -> bar.refresh() }
    }

    private fun shortcut(edge: Int, theme: Theme) = ImageButton(context).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(3), dp(8), dp(3))
        theme.bind(this) { view, palette ->
            // The full-height view is a hit target only. Never stretch a key face with the lift.
            view.background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(palette.keyPressHighlightColor), null, null
            ).apply { radius = view.dp(22) }
        }
        val key = if (edge == Gravity.LEFT) leftKey else rightKey
        setOnLongClickListener {
            if (KeyBindings.opensCompactPicker(context, key)) CompactKeyboardPicker.show(service)
            else LiftTools.configure(context, edge == Gravity.LEFT) { service.showDialog(it) }
            true
        }
        controls.bind(this, key)
        this@LiftBar.addView(this, LayoutParams(dp(54), LayoutParams.MATCH_PARENT, edge or Gravity.CENTER_VERTICAL).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
        })
    }

    fun refreshHandle() {
        val mode = controls.refreshHandle(grip, gripKey)
        indicator.visibility = if (mode == HandleMode.ENABLED) VISIBLE else INVISIBLE
    }

    fun requestedDp() = preview ?: LiftTools.height(context, landscape)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        store.registerOnSharedPreferenceChangeListener(listener)
        inputTools.registerOnSharedPreferenceChangeListener(listener)
        refreshHandle()
        refresh()
    }

    override fun onDetachedFromWindow() {
        store.unregisterOnSharedPreferenceChangeListener(listener)
        inputTools.unregisterOnSharedPreferenceChangeListener(listener)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        refresh()
    }

    var shortcutsVisible = false
        private set

    fun refresh() {
        val active = height >= dp(LiftTools.MIN_HEIGHT) && width >= dp(144) && requestedDp() >= LiftTools.MIN_HEIGHT
        if (active != shortcutsVisible) {
            shortcutsVisible = active
            post { if (isAttachedToWindow) resize() }
        }
        left.visibility = if (active) VISIBLE else GONE
        right.visibility = left.visibility
        if (!active) return
        val options = LiftTools.labels(context)
        val inkOn = (theme as? Theme.Runtime)?.accent != null &&
            inputTools.getBoolean(TypingPreferences.HANDWRITING_ON_KEYBOARD, false)
        for (button in listOf(left, right)) {
            val id = LiftTools.selected(context, button === left, options.keys)
            val ref = if (button === left) leftKey else rightKey
            val shortcut = LiftTools.shortcut(context, ref, id, options)
            button.isSelected = shortcut.inkToggle && inkOn
            button.imageTintList = ColorStateList.valueOf(LiftTools.shortcutInk(theme, button.isSelected))
            button.contentDescription = shortcut.description
            button.setImageDrawable(shortcut.icon)
            button.setOnClickListener {
                if (id == "script") service.postFcitxJob {
                    statusArea().firstOrNull { it.icon.startsWith("fcitx-chttrans") }?.let { activateAction(it.id) }
                } else runTool(id)
            }
        }
    }
}
