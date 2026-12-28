// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop
import org.fcitx.fcitx5.android.data.theme.ThemeTint

/** The first swatch is the actual action key. Artwork only supplies optional alternatives. */
internal object ThemeSwatches {
    fun surfaces(theme: Theme, samples: List<ThemeTint> = emptyList()): List<ThemeTint> {
        val accent = theme.accentKeyBackgroundColor or -0x1000000
        val colors = mutableListOf(accent)
        fun add(rgb: Int) {
            if (colors.size >= 4) return
            val red = rgb shr 16 and 255
            val green = rgb shr 8 and 255
            val blue = rgb and 255
            if (maxOf(red, green, blue) - minOf(red, green, blue) < 24) return
            if (colors.any {
                    val r = red - (it shr 16 and 255)
                    val g = green - (it shr 8 and 255)
                    val b = blue - (it and 255)
                    r * r + g * g + b * b < 42 * 42
                }) return
            colors.add(rgb or -0x1000000)
        }
        samples.forEach { add(it.color) }
        val stops = (theme as? Theme.Builtin)?.gradientColors.orEmpty()
        stops.forEach { add(it) }
        add(theme.genericActiveBackgroundColor)
        add(theme.altKeyBackgroundColor)
        add(theme.keyboardColor)
        // A monochrome image still offers useful shades of its keyboard's own accent.
        val seed = ThemeTint(accent, rich = 75).adjustedColor()
        add(seed)
        add(ThemeTint(seed, shade = -80).adjustedColor())
        add(ThemeTint(seed, shade = 85).adjustedColor())
        if (colors.size == 1) add(CustomThemePalette.fallback().light.accentBackground)
        return colors.map { ThemeTint(it) }
    }

    /** Called off the main thread. Never decode a full-resolution custom photo just for swatches. */
    fun poster(theme: Theme): List<ThemeTint> {
        val image = when (theme) {
            is Theme.Builtin -> theme.backgroundAsset?.let { ThemeSceneryBackdrop.previewBitmap(it) }
            is Theme.Custom -> theme.backgroundImage?.let { sample(it.croppedFilePath) }
            else -> null
        } ?: return emptyList()
        return fromBitmap(image)
    }

    fun fromBitmap(image: Bitmap): List<ThemeTint> {
        val small = Bitmap.createScaledBitmap(image, 56, 32, true)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        return ThemeTint.dominant(pixels).map { ThemeTint(it) }
    }

    private fun sample(path: String): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        if (options.outWidth < 1 || options.outHeight < 1) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) > 384L * options.inSampleSize) {
            options.inSampleSize *= 2
        }
        return BitmapFactory.decodeFile(path, options)
    }
}
