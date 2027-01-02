// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ContrastCheck
import org.fcitx.fcitx5.android.data.theme.KeycapProfile
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.iceKeyboardPalette
import org.fcitx.fcitx5.android.design.KeyMotion

/** A sample and its caption are one target. Only the sample gets a selection outline. */
internal class KeycapChoices(
    private val controls: LinearLayout,
    base: Theme,
    private val labelWidth: Int,
    private val ink: Int,
    private val draft: () -> KeycapStyle,
    private val change: (KeycapStyle) -> Unit
) {
    private val ctx = controls.context
    private fun dp(value: Int) = (ctx.resources.displayMetrics.density * value).toInt()

    // Shared by the swatches and the samples so weighted pixel remainders match, including in RTL.
    fun column(height: Int) = LinearLayout.LayoutParams(0, height, 1f).apply {
        marginStart = dp(3)
        marginEnd = dp(3)
    }

    private fun row(title: TextView) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(title, LinearLayout.LayoutParams(labelWidth, -2))
        controls.addView(this, -1, -2)
    }

    private fun label() = TextView(ctx).apply {
        textSize = 15f
        setTextColor(ink)
    }

    private fun choice(size: Int) = TextView(ctx).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        includeFontPadding = false
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            this, 9, size, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    private val palette = Theme.Runtime(base)
    private val strip = LinearLayout(ctx).also {
        row(label().apply { setText(R.string.cap_profile) }).addView(it, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private inner class Tile(val profile: KeycapProfile, legend: String, title: Int) {
        val outline = GradientDrawable().apply { cornerRadius = dp(12).toFloat() }
        val letter = TextView(ctx).apply {
            text = legend
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
            isDuplicateParentStateEnabled = true
            if (profile == KeycapProfile.MECHANICAL) typeface = Typeface.MONOSPACE
        }
        private val name = choice(11).apply {
            setText(title)
            setTextColor(ink)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private var scale = profile.pressedScale
        private var gentle = false
        private val target = object : LinearLayout(ctx) {
            override fun setPressed(pressed: Boolean) {
                super.setPressed(pressed)
                KeyMotion.press(letter, pressed, scale, gentle)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            contentDescription = name.text
            isFocusable = true
            addView(FrameLayout(ctx).apply {
                background = outline
                isDuplicateParentStateEnabled = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(letter, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, dp(42)))
            addView(name, LinearLayout.LayoutParams(-1, dp(16)))
            setOnClickListener {
                val style = draft()
                if (style.profile != profile) change(style.copy(profile = profile))
            }
            strip.addView(this, column(-2))
        }

        fun paint(style: KeycapStyle, key: Int, glyph: Int, deck: Int, stroke: Int) {
            val sample = style.copy(profile = profile)
            scale = sample.pressScale
            gentle = sample.gentle
            target.isSelected = style.profile == profile
            outline.setColor(ColorUtils.setAlphaComponent(deck, if (target.isSelected) 255 else 142))
            outline.setStroke(if (target.isSelected) dp(2) else 0, stroke)
            val width = dp(if (profile == KeycapProfile.ROUND && !sample.circle) 44 else 33)
            if (letter.minWidth != width) letter.minWidth = width
            val face = if (profile == KeycapProfile.DEFAULT) key else sample.keyColor(profile.material(key), profile.legend(glyph))
            letter.background = sample.sample(ctx, face)
            letter.setTextColor(sample.readableInk(profile.legend(glyph), face, deck))
            letter.gravity = if (sample.cornerLegend) Gravity.TOP or Gravity.LEFT else Gravity.CENTER
            if (sample.cornerLegend) letter.setPadding(dp(7), dp(2), 0, 0)
            else letter.setPadding(0, 0, 0, if (profile == KeycapProfile.MECHANICAL) dp(4) else 0)
        }
    }

    private val tiles = listOf(
        Tile(KeycapProfile.DEFAULT, "a", R.string.cap_profile_default),
        Tile(KeycapProfile.MECHANICAL, "b", R.string.cap_profile_mechanical),
        Tile(KeycapProfile.SOFT, "c", R.string.cap_profile_soft),
        Tile(KeycapProfile.ROUND, "d", R.string.cap_profile_round)
    )

    private inner class Setting(index: Int) {
        private val title = label()
        val line = row(title)
        private val fills = List(2) { GradientDrawable().apply { cornerRadius = dp(12).toFloat() } }
        private val buttons = List(2) { n ->
            choice(13).apply {
                isFocusable = true
                background = InsetDrawable(fills[n], 0, dp(3), 0, dp(3))
                setOnClickListener {
                    val style = draft()
                    if (style.option(index) != (n == 1)) change(style.withOption(index, n == 1))
                }
                line.addView(this, column(dp(40)))
            }
        }

        fun show(label: Int, first: Int, second: Int, selected: Boolean, accent: Int) {
            line.isVisible = true
            if (title.text != ctx.getString(label)) title.setText(label)
            buttons.forEachIndexed { i, button ->
                val caption = ctx.getString(if (i == 0) first else second)
                if (button.text != caption) button.text = caption
                val description = "${title.text} $caption"
                if (button.contentDescription != description) button.contentDescription = description
                button.isSelected = selected == (i == 1)
                button.setTextColor(if (button.isSelected) ThemeContrast.readableOn(accent, ink) else ink)
                fills[i].setColor(if (button.isSelected) accent else ColorUtils.setAlphaComponent(ink, 19))
                fills[i].setStroke(if (button.isSelected) dp(1) else 0, ColorUtils.setAlphaComponent(ink, 96))
            }
        }
    }

    private val first = Setting(0)
    private val second = Setting(1)
    private var lastStyle: KeycapStyle? = null
    private var lastAccent = 0

    fun paint(theme: Theme, style: KeycapStyle) {
        palette.update(theme, style.primaryColor)
        val deck = style.visibleSurface(0, palette.keyboardColor, dimDeck = true)
        val key = style.keyColor(palette.iceKeyboardPalette()?.letter ?: palette.keyBackgroundColor, palette.keyTextColor)
        val glyph = ThemeContrast.readableOn(style.visibleSurface(key, palette.keyboardColor, true), palette.keyTextColor)
        val accent = (style.primaryColor ?: theme.accentKeyBackgroundColor) or -0x1000000
        val stroke = ContrastCheck.readableTint(accent, deck)
        val effective = if (style.glass && !ThemeManager.glassFor(style)) style.copy(glass = false) else style
        tiles.forEach { it.paint(effective, key, glyph, deck, stroke) }
        if (lastStyle?.profile == style.profile && lastStyle?.capOptions == style.capOptions && lastAccent == accent) return
        lastStyle = style
        lastAccent = accent
        when (style.profile) {
            KeycapProfile.DEFAULT -> {
                first.line.isVisible = false
                second.line.isVisible = false
            }
            KeycapProfile.MECHANICAL -> {
                first.show(R.string.cap_travel, R.string.cap_long, R.string.cap_short, style.option(0), accent)
                second.show(R.string.cap_legend, R.string.cap_top_left, R.string.cap_center, style.option(1), accent)
            }
            KeycapProfile.SOFT -> {
                first.show(R.string.cap_rise, R.string.cap_low, R.string.cap_high, style.option(0), accent)
                second.show(R.string.cap_light, R.string.cap_top_left, R.string.cap_top_right, style.option(1), accent)
            }
            KeycapProfile.ROUND -> {
                first.show(R.string.cap_shape, R.string.cap_circle, R.string.cap_pill, style.option(0), accent)
                second.show(R.string.cap_rebound, R.string.cap_bounce, R.string.cap_gentle, style.option(1), accent)
            }
        }
    }
}
