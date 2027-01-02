// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.data.theme.KeycapProfile
import android.os.Build
import android.graphics.drawable.GradientDrawable
import androidx.core.view.doOnLayout
import androidx.core.view.descendants
import androidx.core.view.doOnAttach
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.theme.ThemeTint
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import org.fcitx.fcitx5.android.ui.main.settings.styleControl
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager

internal object ThemeAdjustmentControls {
    // New video themes play the whole source. A photo remains still on reset.
    fun defaults(theme: Theme) = KeycapStyle(
        photoMotion = (theme as? Theme.Custom)?.backgroundImage?.videoLoop == true
    )

    /** Repaint only colour-bearing controls. Keep the slider and current gesture alive. */
    fun tintControls(panel: LinearLayout, accent: Int, surface: Int) {
        val active = android.content.res.ColorStateList.valueOf(accent)
        val muted = android.content.res.ColorStateList.valueOf(
            org.fcitx.fcitx5.android.data.theme.ContrastCheck.mix(surface, accent, 22))
        val checked = intArrayOf(android.R.attr.state_checked)
        val unchecked = intArrayOf(-android.R.attr.state_checked)
        for (v in panel.descendants) {
            when (v) {
                is Slider -> {
                    v.setThumbTintList(active)
                    v.setTrackActiveTintList(active)
                    v.setTrackInactiveTintList(muted)
                    v.setHaloTintList(active)
                }
                is com.google.android.material.materialswitch.MaterialSwitch -> {
                    val off = v.trackTintList?.getColorForState(unchecked, muted.defaultColor) ?: muted.defaultColor
                    v.trackTintList = android.content.res.ColorStateList(
                        arrayOf(checked, intArrayOf()), intArrayOf(accent, off))
                    val on = if (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > .179)
                        android.graphics.Color.BLACK else android.graphics.Color.WHITE
                    val thumb = v.thumbTintList?.getColorForState(unchecked, on) ?: on
                    v.thumbTintList = android.content.res.ColorStateList(
                        arrayOf(checked, intArrayOf()), intArrayOf(on, thumb))
                }
                is TextView -> if (v.text == panel.context.getString(R.string.theme_reset_color) ||
                    v.text == panel.context.getString(R.string.cap_reset)) v.setTextColor(accent)
            }
        }
    }

    fun toggle(panel: LinearLayout, label: Int, ink: Int, checked: Boolean) =
        com.google.android.material.materialswitch.MaterialSwitch(panel.context).apply {
            setText(label)
            setTextColor(ink)
            textSize = 15f
            minHeight = (resources.displayMetrics.density * 48).toInt()
            isChecked = checked
            panel.addView(this, LinearLayout.LayoutParams(-1, -2))
        }

    fun bind(
        controls: LinearLayout, baseTheme: Theme, onSurface: Int, onSurfaceVariant: Int, primary: Int,
        binders: MutableList<() -> Unit>, draft: () -> KeycapStyle, setDraft: (KeycapStyle) -> Unit,
        draftColors: () -> List<ThemeTint> = { emptyList() },
        currentTheme: () -> Theme = { ThemeManager.characterPreview(baseTheme) },
        resetRange: () -> Unit = {},
        render: () -> Unit
    ) {
        val ctx = controls.context
        fun dp(value: Int) = (ctx.resources.displayMetrics.density * value).toInt()
        fun getString(id: Int) = ctx.getString(id)
        fun text(label: String, size: Float, ink: Int) = TextView(ctx).apply {
            text = label
            textSize = size
            setTextColor(ink)
        }
        val stacked = ctx.resources.configuration.run { screenWidthDp < 355 || fontScale > 1.2f }
        val labelWidth = dp(if (ctx.resources.configuration.fontScale > 1.05f) 88 else 78)
        val showKeys = ThemeManager.prefs.keyBorder.getValue() || ThemeManager.isCharacter(baseTheme)
        val available = ThemeAdjustment.available(showKeys, Build.VERSION.SDK_INT)
        if (ThemeAdjustment.GLASS in available) {
            val glass = toggle(controls, R.string.glass_enabled, onSurface, draft().glass)
            glass.id = R.id.keyboard_glass_switch
            binders.add { glass.isChecked = draft().glass }
            glass.setOnCheckedChangeListener { _, checked ->
                if (checked != draft().glass) {
                    setDraft(draft().copy(glass = checked))
                    binders.forEach { it() }
                    render()
                }
            }
        }
        if (baseTheme is Theme.Custom && baseTheme.backgroundImage != null) {
            val motion = toggle(controls, R.string.theme_photo_motion, onSurface, draft().photoMotion)
            motion.setOnCheckedChangeListener { _, checked ->
                if (checked != draft().photoMotion) {
                    setDraft(draft().copy(photoMotion = checked))
                    render()
                }
            }
            binders.add { motion.isChecked = draft().photoMotion }
        }
        val swatches = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = text(getString(R.string.theme_main_colors), 15f, onSurface)
        header.addView(title, LinearLayout.LayoutParams(labelWidth, -2))
        header.addView(swatches, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(header, -1, -2)
        val caps = KeycapChoices(controls, baseTheme, labelWidth, onSurface, draft) {
            setDraft(it)
            binders.forEach { sync -> sync() }
            render()
        }
        fun paintCaps() = caps.paint(currentTheme(), draft())
        var samplesPending = false
        fun scheduleSamples() {
            if (samplesPending) return
            samplesPending = true
            controls.postOnAnimation {
                samplesPending = false
                paintCaps()
            }
        }

        fun slider(
            label: Int, minimum: Int, visible: () -> Boolean = { true },
            read: KeycapStyle.() -> Int, maximum: Int = 100, update: KeycapStyle.(Int) -> KeycapStyle
        ) {
            val caption = getString(label)
            fun display(value: Int) = if (label == R.string.cap_roundness && value == 0)
                getString(R.string.cap_auto) else "$value%"
            val line = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(if (stacked) 26 else 48)
            }
            line.addView(text(caption, 15f, onSurface), if (stacked) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(labelWidth, -2))
            val amount = text(display(draft().read()), 13f, onSurfaceVariant).apply {
                gravity = Gravity.END
                fontFeatureSettings = "tnum"
                setPaddingRelative(dp(8), 0, 0, 0)
            }
            line.addView(amount, LinearLayout.LayoutParams(if (stacked) -2 else dp(58), -2))
            controls.addView(line)
            val bar = Slider(ctx).apply {
                contentDescription = caption
                valueFrom = minimum.toFloat()
                valueTo = maximum.toFloat()
                stepSize = 1f
                value = draft().read().toFloat()
                styleControl(amount, discrete = false)
                labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_FLOATING
                setLabelFormatter { display(it.toInt()) }
                ViewCompat.setStateDescription(this, amount.text)
                addOnChangeListener { slider, newValue, fromUser ->
                    val next = newValue.toInt()
                    amount.text = display(next)
                    ViewCompat.setStateDescription(slider, amount.text)
                    if (fromUser) {
                        setDraft(draft().update(next))
                        scheduleSamples()
                        render()
                    }
                }
            }
            val resetParameter = {
                val value = KeycapStyle().read()
                if (value != draft().read()) {
                    setDraft(draft().update(value))
                    bar.value = value.toFloat()
                    paintCaps()
                    render()
                }
            }
            line.setOnLongClickListener {
                resetParameter()
                true
            }
            ViewCompat.addAccessibilityAction(bar, getString(R.string.cap_reset)) { _, _ ->
                resetParameter()
                true
            }
            if (stacked) controls.addView(bar, LinearLayout.LayoutParams(-1, dp(48)))
            else line.addView(bar, 1, LinearLayout.LayoutParams(0, dp(48), 1f))
            val sync = {
                line.isVisible = visible()
                bar.isVisible = line.isVisible
                val current = draft().read()
                bar.value = current.toFloat()
                amount.text = display(current)
                ViewCompat.setStateDescription(bar, amount.text)
            }
            binders.add(sync)
            sync()
        }

        var editing = false
        var sources = ThemeSwatches.surfaces(baseTheme)
        var palette = sources
        var selectedIndex = 0
        fun paintColors() {
            for (i in 0 until swatches.childCount) {
                val entry = palette.getOrNull(i) ?: continue
                val chip = swatches.getChildAt(i) as TextView
                val color = entry.adjustedColor()
                chip.isSelected = selectedIndex == i
                val mark = if (chip.isSelected) "✓" else ""
                if (chip.text != mark) chip.text = mark
                chip.setTextColor(if (androidx.core.graphics.ColorUtils.calculateLuminance(color) > .179)
                    android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                val fill = chip.background as GradientDrawable
                fill.setColor(color)
                fill.setStroke(dp(if (chip.isSelected) 2 else 1), if (chip.isSelected) primary
                    else androidx.core.graphics.ColorUtils.setAlphaComponent(onSurface, 50))
            }
        }
        val editor = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        val resetColor = text(getString(R.string.theme_reset_color), 14f, primary).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
        }
        val board = ThemeColorBoard(ctx) { next ->
            palette = palette.mapIndexed { index, entry -> if (index == selectedIndex) next else entry }
            setDraft(draft().copy(primaryColorIndex = selectedIndex, tints = palette))
            paintColors()
            scheduleSamples()
            render()
        }
        editor.addView(resetColor, LinearLayout.LayoutParams(labelWidth, -2))
        editor.addView(board, LinearLayout.LayoutParams(0, dp(108), 1f).apply {
            setMargins(dp(3), dp(4), dp(3), dp(6))
        })
        controls.addView(editor, -1, -2)
        fun updateBoard() {
            val entry = palette.getOrNull(selectedIndex)
            editor.isVisible = editing && entry != null
            if (editor.isVisible && entry != null) board.show(entry)
        }
        fun syncColors() {
            val style = draft()
            val active = style.tints.getOrNull(style.primaryColorIndex)
            val choices = draftColors().ifEmpty {
                val theme = currentTheme()
                if (theme === baseTheme) sources else ThemeSwatches.surfaces(theme)
            }
            // Keep a saved selection even if a previous version used a poster-only palette.
            // Never write a new preference just because the controls were opened.
            palette = when {
                active == null -> choices
                style.tints.first().color == choices.first().color && style.tints.size > 1 -> style.tints
                else -> (listOf(choices.first(), active) + choices.drop(1))
                    .distinctBy { it.color }.take(4).map { if (it.color == active.color) active else it }
            }
            if (palette.size < 4) {
                val seed = palette.first()
                val used = palette.mapTo(mutableSetOf()) { it.adjustedColor() }
                val candidates = listOf(-40, 45, -75, 75, -100, 100)
                    .map { ThemeTint(seed.copy(shade = it).adjustedColor()) }
                    .filter { used.add(it.color) }
                palette = (palette + candidates).take(4)
            }
            selectedIndex = if (active == null) 0 else palette.indexOf(active).coerceAtLeast(0)
            if (active == null) editing = false
            if (swatches.childCount != palette.size) {
                swatches.removeAllViews()
                palette.indices.forEach { i ->
                    swatches.addView(text("", 18f, onSurface).apply {
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat() }
                        contentDescription = ctx.getString(R.string.theme_swatch_index, i + 1)
                        setOnClickListener {
                            editing = selectedIndex != i || !editing
                            selectedIndex = i
                            setDraft(draft().copy(primaryColorIndex = i, tints = palette))
                            render()
                            paintColors()
                            paintCaps()
                            updateBoard()
                            if (editing) editor.doOnLayout {
                                it.requestRectangleOnScreen(android.graphics.Rect(0, -header.height, it.width, it.height))
                            }
                        }
                    }, caps.column(dp(38)))
                }
            }
            paintColors()
            paintCaps()
            updateBoard()
        }
        resetColor.setOnClickListener {
            if (!editing) return@setOnClickListener
            editing = false
            setDraft(draft().copy(primaryColorIndex = -1, tints = emptyList()))
            syncColors()
            render()
        }
        binders.add { syncColors() }
        syncColors()
        swatches.doOnAttach { view ->
            view.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                val poster = withContext(Dispatchers.IO) { ThemeSwatches.poster(baseTheme) }
                if (poster.isNotEmpty() && view.isAttachedToWindow) {
                    sources = ThemeSwatches.surfaces(baseTheme, poster)
                    syncColors()
                }
            }
        }

        fun keycapsVisible() = showKeys || draft().profile != KeycapProfile.DEFAULT || (Build.VERSION.SDK_INT >= 31 && draft().glass)
        slider(R.string.cap_roundness, 0, ::keycapsVisible, { roundness }) { copy(roundness = it) }
        slider(R.string.cap_opacity, KeycapStyle.MIN_OPACITY, ::keycapsVisible, { opacity }) { copy(opacity = it) }
        slider(R.string.keyboard_brightness, KeycapStyle.MIN_BRIGHTNESS,
            read = { brightness }, maximum = KeycapStyle.MAX_BRIGHTNESS) {
            copy(brightness = it)
        }
        if (ctx is CustomThemeActivity) {
            controls.addView(text(getString(R.string.cap_reset), 14f, primary).apply {
                minimumHeight = dp(48)
                gravity = Gravity.CENTER
                setOnClickListener {
                    setDraft(defaults(currentTheme()))
                    resetRange()
                    binders.forEach { it() }
                    render()
                }
            })
        }
    }
}
