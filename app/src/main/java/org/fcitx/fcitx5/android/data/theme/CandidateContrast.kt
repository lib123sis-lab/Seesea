// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Color
import androidx.core.graphics.ColorUtils

/** Floating candidates sit on the deck surface. Their bar and key palettes can differ. */
object FloatingContrast {
    fun readableOn(theme: Theme, preferred: Int): Int {
        val base = ColorUtils.setAlphaComponent(theme.backgroundColor, 255)
        if (ColorUtils.calculateContrast(preferred, base) >= 4.5) return preferred
        return if (ColorUtils.calculateContrast(Color.WHITE, base) >= 4.5) Color.WHITE else Color.BLACK
    }
}

/** Candidate controls are drawn over the bar, not over translucent letter keys. */
internal val Theme.barInk: Int
    get() {
        val ink = ColorUtils.setAlphaComponent(candidateTextColor, 255)
        if (ink == Color.WHITE) return ink
        val base = ColorUtils.setAlphaComponent(barColor, 255)
        if (ColorUtils.calculateContrast(ink, base) >= 4.5) return ink
        return if (ColorUtils.calculateContrast(Color.WHITE, base) >= 4.5) Color.WHITE else Color.BLACK
    }

/** Smallest neutral wash needed over the worst case of the live background. */
internal fun Theme.barWash(layerAlpha: Float, ink: Int = barInk, glass: Boolean = ThemeManager.glassActive): Int {
    val lightInk = ColorUtils.calculateContrast(ink, Color.BLACK) >= 4.5
    val pole = if (lightInk) Color.BLACK else Color.WHITE
    val behind = if (lightInk) Color.WHITE else Color.BLACK
    // GlassSurface paints a translucent base, then white highlights. Account for
    // both highlights at their peak before compositing the view over a photo.
    var layer = ColorUtils.setAlphaComponent(barColor, if (glass) 232 else 255)
    if (glass && lightInk) {
        layer = ColorUtils.compositeColors(if (isDark) 0x16ffffff else 0x46ffffff, layer)
        layer = ColorUtils.compositeColors(if (isDark) 0x20ffffff else 0x32ffffff, layer)
    }
    val surface = ColorUtils.compositeColors(
        ColorUtils.setAlphaComponent(layer, (Color.alpha(layer) * layerAlpha).toInt()), behind
    )
    for (step in 0..20) {
        val wash = ColorUtils.setAlphaComponent(pole, step * 255 / 20)
        if (ColorUtils.calculateContrast(ink, ColorUtils.compositeColors(wash, surface)) >= 4.5) return wash
    }
    return pole
}
