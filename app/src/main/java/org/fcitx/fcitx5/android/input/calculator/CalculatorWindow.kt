// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.calculator

import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.data.theme.*
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.input.bar.ControlGestures.Companion.onPanelClick
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ImageButton
import android.widget.TextView
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import kotlin.math.abs
import kotlin.math.min
import org.fcitx.fcitx5.android.R

/** Short-lived local calculator. No history, clipboard polling, network or background job. */
class CalculatorWindow : InputWindow.ExtendedInputWindow<CalculatorWindow>(), InputBroadcastReceiver {
    private val service by manager.inputMethodService()
    private val theme by manager.theme()
    private val modes: InputModeController by manager.must()
    // Lazy on purpose: the window is constructed before InputWindowManager puts it into the
    // dependency scope, so resolving the IME service eagerly in the constructor throws and the
    // whole mode switch fails with the generic "计算器打开失败" toast.  Every other window
    // (clipboard/translation/handwriting/editor info) is lazy here as well.
    override val title by lazy { service.getString(R.string.i18n_m2_calculator_title) }
    override val useTransitions = false
    override val showTitle = false
    private lateinit var header: LinearLayout
    private var panel: LinearLayout? = null
    private var bottomInset = 0

    internal fun setSafeBottom(px: Int) {
        bottomInset = px
        panel?.let { view ->
            val bottom = view.paddingTop + px
            if (view.paddingBottom != bottom) {
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom)
            }
        }
    }
    override fun onCreateBarExtension(): View = header
    private val state = CalculatorState()
    private var active = false
    private var inputSession = -1L
    private var connection: InputConnection? = null
    private lateinit var expression: TextView
    private lateinit var output: TextView
    private lateinit var mascot: MascotArtworkView

    private fun current() = active && inputSession == service.inputSessionId &&
        connection != null && connection === service.currentInputConnection

    private fun render() {
        expression.text = state.expression.replace('*', '×').replace('/', '÷').replace('-', '−')
        output.text = state.error.ifEmpty { state.result ?: "0" }
        output.isEnabled = current() && state.result != null && state.error.isEmpty()
        output.alpha = if (output.isEnabled) 1f else 0.6f
        if (::mascot.isInitialized) mascot.showPhase(when {
            !active -> null
            state.error.isNotEmpty() -> ToolPhase.ERROR
            state.result != null -> ToolPhase.READY
            else -> ToolPhase.CALCULATING
        })
    }

    override fun onCreateView(): View {
        fun label(size: Float) = TextView(context).apply {
            textSize = size; themeText(theme) { it.keyTextColor }
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1; ellipsize = TextUtils.TruncateAt.START
            includeFontPadding = false
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val resultRadius = context.dp(12).toFloat()
        expression = label(26f)
        output = label(44f).apply {
            isClickable = true; isFocusable = true
            contentDescription = context.getString(R.string.i18n_m2_calculator_result_desc)
            theme.bind(this) { view, palette ->
                val art = if (ThemeManager.glassActive) null else CalculatorArtworkDrawable.palette(palette.name)
                val shape = GradientDrawable().apply {
                    setColor(if (art?.family == 2) android.graphics.Color.rgb(255, 249, 232) else if (art != null) android.graphics.Color.TRANSPARENT else palette.altKeyBackgroundColor)
                    if (art?.family == 2) this.shape = GradientDrawable.OVAL else cornerRadius = resultRadius
                }
                val mask = GradientDrawable().apply { setColor(android.graphics.Color.WHITE); cornerRadius = resultRadius }
                val face = if (ThemeManager.glassActive) {
                    shape.alpha = 116
                    palette.glassKeySurface(shape, resultRadius, context.dp(1))
                } else shape
                view.background = RippleDrawable(ColorStateList.valueOf((palette.altKeyTextColor and 0x00ffffff) or 0x24000000), face, mask)
                view.setTextColor(if (art?.family == 2) android.graphics.Color.rgb(52, 40, 32) else art?.fieldInk ?: palette.altKeyTextColor)
            }
            setPadding(context.dp(8), 0, context.dp(8), 0)
            onPanelClick(InputFeedbacks.SoundEffect.Return, accept = {
                current() && state.error.isEmpty() && state.result != null
            }) {
                val result = state.result ?: return@onPanelClick
                active = false; isEnabled = false
                mascot.playAction(CharacterActionPolicy.Action.SUCCESS)
                service.commitText(result); modes.returnToMode(); modes.restoreCalculatorPreedit()
            }
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            theme.bind(this) { view, palette -> view.setBackgroundColor(palette.keyboardColor.panelFill()) }
            // A narrower frame hands the freed space to the keys without moving the artwork band.
            val padding = context.dp(4)
            setPadding(padding, padding, padding, padding + bottomInset)
            panel = this
        }
        val labels = mutableListOf<Pair<TextView, Float>>(expression to 26f, output to 44f)
        // Taller keys read as rounded rectangles; the old 24dp radius made them look like pills.
        val keyRadius = context.dp(18).toFloat()
        fun keyView(key: String, role: Int = 0, maximumSp: Float = 26f): TextView = TextView(context).apply {
            text = if (key == "C") "AC" else key
            gravity = Gravity.CENTER
            textSize = maximumSp
            includeFontPadding = false
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            isClickable = true; isFocusable = true
            theme.bind(this) { view, palette ->
                val art = if (ThemeManager.glassActive) null else CalculatorArtworkDrawable.palette(palette.name)
                val fill = when (role) { 3 -> art?.control ?: palette.altKeyBackgroundColor
                    2 -> palette.accentKeyBackgroundColor
                    1 -> art?.action ?: palette.altKeyBackgroundColor; else -> palette.keyBackgroundColor }
                val foreground = when (role) { 3 -> art?.controlInk ?: palette.altKeyTextColor
                    2 -> palette.accentKeyTextColor
                    1 -> art?.actionInk ?: palette.altKeyTextColor; else -> palette.keyTextColor }
                view.setTextColor(foreground)
                val shape = GradientDrawable().apply {
                    setColor(fill); cornerRadius = keyRadius
                }
                val mask = GradientDrawable().apply {
                    setColor(android.graphics.Color.WHITE); cornerRadius = keyRadius
                }
                val face = if (ThemeManager.glassActive) {
                    shape.alpha = if (role == 2) 225 else 158
                    palette.glassKeySurface(shape, keyRadius, context.dp(1))
                } else shape
                view.background = RippleDrawable(ColorStateList.valueOf((foreground and 0x00ffffff) or 0x24000000), face, mask)
            }
            contentDescription = when (key) { "C" -> context.getString(R.string.i18n_m2_calculator_clear); "⌫" -> context.getString(R.string.i18n_m2_calculator_backspace)
                "÷" -> context.getString(R.string.i18n_m2_calculator_divide); "×" -> context.getString(R.string.i18n_m2_calculator_multiply); "−" -> context.getString(R.string.i18n_m2_calculator_minus); "+" -> context.getString(R.string.i18n_m2_calculator_plus); else -> key }
            val sound = if (key == "⌫" || key == "C") InputFeedbacks.SoundEffect.Delete
                else InputFeedbacks.SoundEffect.Standard
            onPanelClick(sound, accept = {
                val valid = current()
                if (!valid) {
                    output.text = context.getString(R.string.i18n_m2_calculator_input_changed)
                    output.isEnabled = false
                }
                valid
            }) {
                state.press(key)
                render()
            }
            labels += this to maximumSp
        }
        // Back is local to this panel: it never depends on the shared candidate/toolbar state.
        header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            theme.bind(this) { view, palette ->
                val art = if (ThemeManager.glassActive) null else CalculatorArtworkDrawable.palette(palette.name)
                view.setBackgroundColor(if (art?.family == 1) art.field else palette.keyboardColor.panelFill())
            }
            // Platform click dispatch avoids CustomGestureView's forced down/up feedback,
            // and a canceled touch therefore never produces calculator feedback.
            val back = ImageButton(context).apply {
                setImageResource(org.fcitx.fcitx5.android.R.drawable.ic_baseline_arrow_back_24)
                setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
                theme.bind(this) { view, palette ->
                    val art = if (ThemeManager.glassActive) null else CalculatorArtworkDrawable.palette(palette.name)
                    view.imageTintList = ColorStateList.valueOf(if (art?.family == 1) art.fieldInk else palette.altKeyTextColor)
                    val shape = GradientDrawable().apply {
                        setColor(if (art?.family == 1) art.field else palette.keyboardColor.panelFill()); cornerRadius = keyRadius
                    }
                    val mask = GradientDrawable().apply {
                        setColor(android.graphics.Color.WHITE); cornerRadius = keyRadius
                    }
                    view.background = RippleDrawable(ColorStateList.valueOf(
                        (palette.altKeyTextColor and 0x00ffffff) or 0x24000000), shape, mask)
                }
                contentDescription = context.getString(R.string.i18n_m2_calculator_back); isFocusable = true
                onPanelClick {
                    active = false; modes.returnToMode()
                }
            }
            addView(back, LinearLayout.LayoutParams(context.dp(48), -1))
            addView(TextView(context).apply {
                text = context.getString(R.string.i18n_m2_calculator_title); textSize = 16f; includeFontPadding = false
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                theme.bind(this) { view, palette ->
                    val art = if (ThemeManager.glassActive) null else CalculatorArtworkDrawable.palette(palette.name)
                    view.setTextColor(if (art?.family == 1) art.fieldInk else palette.keyTextColor)
                }
            }, LinearLayout.LayoutParams(-2, -2))
            theme.bind(expression) { view, palette ->
                val art = if (ThemeManager.glassActive) null else CalculatorArtworkDrawable.palette(palette.name)
                view.setTextColor(if (art?.family == 1) art.fieldInk else palette.keyTextColor)
            }
            addView(expression, LinearLayout.LayoutParams(0, -1, 1f).apply {
                setMargins(context.dp(8), 0, context.dp(8), 0)
            })

        }
        // Share the compact display band with editing controls, reclaiming a whole key row.
        // All children are weighted inside the existing keyboard area; no fixed minimum height.
        val controls = LinearLayout(context).apply {
            for (key in listOf("C", "⌫")) {
                addView(keyView(key, 3, 18f), LinearLayout.LayoutParams(context.dp(48), -1).apply {
                    setMargins(context.dp(2),context.dp(2),context.dp(2),context.dp(2))
                })
            }
        }
        val display = LinearLayout(context).apply {
            theme.bind(this) { view, palette ->
                view.background = if (ThemeManager.glassActive) null else CalculatorArtworkDrawable.forTheme(palette.name) ?: GradientDrawable().apply {
                    setColor(palette.keyBackgroundColor); cornerRadius = context.dp(22).toFloat()
                }
            }
            // The result is the main quiet shape of this composition. There is no
            // picture frame or separate artwork slot competing with the readout.
            addView(output, LinearLayout.LayoutParams(0, -1, 1f).apply {
                setMargins(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            })
        }
        display.addView(controls, 0, LinearLayout.LayoutParams(-2, -1))
        // The panel replaces the whole keyboard, so the toolbar character is not on screen:
        // keep a small character here and let it act out the calculation.
        mascot = MascotArtworkView(context).apply {
            pose = MascotArtworkView.Pose.Typing
            hideWhenOriginal = true
            requiresInputSession = true
            isClickable = true; isFocusable = true
            onPanelClick { reactToTap() }
            contentDescription = context.getString(R.string.i18n_m2_calculator_mascot_desc)
        }
        display.addView(mascot, LinearLayout.LayoutParams(context.dp(52), -1))
        root.addView(display, LinearLayout.LayoutParams(-1, 0, 2.0f).apply {
            setMargins(context.dp(2), context.dp(2), context.dp(2), context.dp(6))
        })
        val rows = listOf(listOf("7", "8", "9", "÷"), listOf("4", "5", "6", "×"),
            listOf("1", "2", "3", "−"), listOf("0", ".", "+"))
        for (keys in rows) {
            val row = LinearLayout(context)
            for (key in keys) {
                val role = if (key in listOf("÷", "×", "−", "+")) 1 else 0
                row.addView(keyView(key, role, 28f), LinearLayout.LayoutParams(0, -1, if (key == "0") 2f else 1f).apply {
                    setMargins(context.dp(2),context.dp(2),context.dp(2),context.dp(2))
                })
            }
            root.addView(row, LinearLayout.LayoutParams(-1, 0, 1.0f))
        }
        // Fit measured font metrics to each actual row, including landscape and larger system fonts.
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            for ((label, maximumSp) in labels) {
                val available = label.height - label.paddingTop - label.paddingBottom
                if (available > 0 && label.paint.fontSpacing > 0f) {
                    val lineHeightRatio = label.paint.fontSpacing / label.textSize
                    val fitPx = available / lineHeightRatio * 0.94f
                    val targetPx = maximumSp * context.resources.displayMetrics.scaledDensity
                    val pixels = min(targetPx, fitPx)
                    if (abs(label.textSize - pixels) > 0.1f)
                        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, pixels)
                }
            }
        }
        render()
        return root
    }

    override fun onAttached() {
        active = true; inputSession = service.inputSessionId; connection = service.currentInputConnection
        state.clear(); render()
    }
    override fun onDetached() { mascot.showPhase(null); active = false; connection = null; state.clear() }
    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        active = false; connection = null; state.clear(); render()
    }
}
