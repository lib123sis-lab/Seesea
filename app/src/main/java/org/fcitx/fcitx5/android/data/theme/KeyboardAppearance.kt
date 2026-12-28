// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

/** Capture the mutable runtime palette and preferences once, before queued rendering. */
internal data class KeyboardAppearance(
    val theme: Theme,
    val style: KeycapStyle,
    val border: Boolean,
    val radius: Float
) {
    companion object {
        fun capture(context: Context, palette: Theme, border: Boolean, draft: KeycapStyle? = null): KeyboardAppearance {
            val source = if (palette is Theme.Runtime) palette.source else palette
            return KeyboardAppearance(source, draft ?: KeycapStyle.read(context, source.name),
                border, ThemeManager.prefs.keyRadius.getValue().toFloat())
        }
    }

    fun backdrop(context: Context, photo: Drawable? = null, allowMotion: Boolean = false,
        poster: Bitmap? = null): Drawable = theme.render(context, border, photo, allowMotion, poster)

    private fun Theme.render(context: Context, keyBorder: Boolean, photo: Drawable?, allowMotion: Boolean,
        poster: Bitmap?): Drawable {
        if (this is Theme.Builtin && backgroundAsset != null && SceneryPhoto.supported(this)) {
            return SceneryPhoto(backgroundDrawable(keyBorder), name, backgroundAsset, style,
                allowMotion && style.waterMotion && SceneryPhoto.hasWater(name), poster)
        }
        if (this is Theme.Builtin && backgroundAsset != null && CelestialBackdrop.isUniverse(this)) {
            return CelestialBackdrop(style.toned(backgroundDrawable(keyBorder)), name, backgroundAsset,
                CelestialBackdrop.enabled(this, style, allowMotion), poster)
        }
        if (allowMotion && style.gradientMotion && this is Theme.Builtin && hasGradient) {
            return style.toned(GradientBackdrop(this, allowMotion = true))
        }
        if (this !is Theme.Custom || backgroundImage == null) return style.toned(backgroundDrawable(keyBorder))
        // Above baseline the shared backdrop layer lifts all scene types, including videos.
        val brightness = backgroundImage.brightness * style.brightness.coerceAtMost(100) / 100
        val source = photo ?: backgroundDrawable(keyBorder)
        val still = style.copy(brightness = brightness).backdrop(context, source)
        if (!allowMotion || !style.photoMotion || source !is BitmapDrawable) return still
        if (!backgroundImage.videoLoop) return PhotoDrift(still)
        return VideoPoster(still, backgroundImage, style.copy(brightness = brightness), keyTextColor)
    }
}
