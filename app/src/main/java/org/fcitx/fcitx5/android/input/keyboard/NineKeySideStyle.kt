/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.core.view.descendants
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.iceKeyboardPalette
import android.graphics.Paint
import android.graphics.drawable.Drawable

/** Paint and contrast belong to the palette. Scroll, gestures and active rows stay on the column. */
internal class NineKeySideStyle(
    private val context: Context,
    private val theme: Theme,
) {
    private val resources get() = context.resources
    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private lateinit var sideStyle: KeycapStyle
    fun markSelection(label: TextView, selected: Boolean) {
        label.isSelected = selected
        val tinted = selected && sideStyle.opacity > 0 &&
            (if (theme is Theme.Runtime) theme.accent != null else sideStyle.primaryColor != null)
        label.background = if (tinted) slotBackground(active = true) else null
        applySideInk(label, tinted)
    }

    fun applySideInk(label: TextView, active: Boolean) {
        label.setKeyLegend(sideInk(active), sideStyle.opacity)
    }

    private fun sideInk(active: Boolean): Int {
        if (sideStyle.opacity == 0) return sideStyle.readableInk(
            theme.keyTextColor, android.graphics.Color.TRANSPARENT, theme.backgroundColor, dimDeck = !glass)
        val key = when {
            active -> theme.accentKeyBackgroundColor
            glass -> androidx.core.graphics.ColorUtils.setAlphaComponent(theme.keyBackgroundColor, 120)
            else -> theme.altKeyBackgroundColor
        }
        val ink = if (active) theme.accentKeyTextColor else theme.altKeyTextColor
        val surface = sideStyle.visibleSurface(key, theme.backgroundColor, dimDeck = !glass)
        if (androidx.core.graphics.ColorUtils.calculateContrast(ink, surface) >= 4.5) return ink
        return if (androidx.core.graphics.ColorUtils.calculateContrast(android.graphics.Color.WHITE, surface) >= 4.5)
            android.graphics.Color.WHITE else android.graphics.Color.BLACK
    }
    private val landscape get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val verticalGap get() = with(ThemeManager.prefs) {
        dp((if (landscape) keyVerticalMarginLandscape else keyVerticalMargin).getValue().toFloat())
    }
    private val glass = ThemeManager.glassActive
    private val sideGap = ThemeManager.prefs.run {
        dp((if (landscape) keyHorizontalMarginLandscape else keyHorizontalMargin).getValue().toFloat())
    }
    private var columnSurface: Drawable? = null
    val columnInset = verticalGap
    val separator = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = resources.displayMetrics.density.coerceAtLeast(1f)
    }

    fun edge(padding: Int) = padding + dp(6f) + if (glass) sideGap else 0

    fun surface(): Drawable = columnSurface ?: slotBackground().also { columnSurface = it }

    fun refresh(column: NineKeySideColumn, activeRowLabel: TextView?, palette: Theme) {
        sideStyle = KeycapStyle.read(context, palette.name)
        columnSurface = null
        separator.color = sideInk(false)
        separator.alpha = 76 * sideStyle.opacity / 100
        for (label in column.descendants.filterIsInstance<TextView>()) {
            if (label === activeRowLabel) {
                (label.parent as? View)?.background = slotBackground(active = true)
                applySideInk(label, true)
            } else markSelection(label, label.isSelected)
        }
    }

    fun slotBackground(active: Boolean = false): Drawable {
        val color = when {
            active -> theme.accentKeyBackgroundColor
            glass -> theme.keyBackgroundColor
            else -> theme.altKeyBackgroundColor
        }
        val prefs = ThemeManager.prefs
        if (glass) {
            val radius = when {
                sideStyle.roundness > 0 -> dp(24f * sideStyle.roundness / 100f)
                prefs.keyRadius.getValue() == 4 -> dp(11f)
                else -> dp(prefs.keyRadius.getValue().toFloat())
            }.toFloat()
            val fill = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = radius
                setColor(color)
            }
            // Inset the complete face once so the outer gutter shows only the keyboard backdrop.
            val face = theme.glassKeySurface(fill, radius, dp(1f))
            val glassFill = if (active) 235 else 120
            val surface = sideStyle.decorate(context, face, glassFill)
            return android.graphics.drawable.InsetDrawable(surface, sideGap, verticalGap, sideGap, verticalGap)
        }
        val surface = shadowedKeyBackgroundDrawable(
            color,
            theme.keyShadowColor,
            when {
                sideStyle.roundness > 0 -> dp(24f * sideStyle.roundness / 100f)
                theme.iceKeyboardPalette() != null && prefs.keyRadius.getValue() == 4 -> dp(8f)
                else -> dp(prefs.keyRadius.getValue().toFloat())
            }.toFloat(),
            dp(1f),
            dp((if (landscape) prefs.keyHorizontalMarginLandscape else prefs.keyHorizontalMargin).getValue().toFloat()),
            verticalGap,
        )
        return sideStyle.decorate(context, surface)
    }
}
