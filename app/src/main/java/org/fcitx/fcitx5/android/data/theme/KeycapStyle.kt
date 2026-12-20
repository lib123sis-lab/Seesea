// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import androidx.core.graphics.ColorUtils
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.Build
import androidx.annotation.RequiresApi

/** Each saved theme name has independent surface settings. Text and touch bounds stay intact. */
internal data class KeycapStyle(val blur: Int = 0, val opacity: Int = 100, val roundness: Int = 0,
    val brightness: Int = 100, val photoBlur: Int = 0, val tone: Int = 0, val celestialMotion: Boolean = false,
    val sceneryPhoto: Boolean = celestialMotion, val waterMotion: Boolean = false, val photoMotion: Boolean = false) {
    companion object {
        const val MIN_OPACITY = 35
        private const val MAX_BLUR_DP = 3f
        private fun prefs(context: Context) = context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE)

        fun read(context: Context, name: String): KeycapStyle {
            val store = prefs(context)
            return KeycapStyle(
                store.getInt("blur:$name", 0).coerceIn(0, 100),
                store.getInt("opacity:$name", 100).coerceIn(MIN_OPACITY, 100),
                store.getInt("roundness:$name", 0).coerceIn(0, 100),
                store.getInt("brightness:$name", 100).coerceIn(40, 100),
                store.getInt("photoBlur:$name", 0).coerceIn(0, 100),
                store.getInt("tone:$name", 0).coerceIn(-100, 100),
                store.getInt("celestialMotion:$name", 0) == 1,
                // Older universe presets only stored the motion flag.
                store.getInt("sceneryPhoto:$name", store.getInt("celestialMotion:$name", 0)) == 1,
                store.getInt("waterMotion:$name", 0) == 1,
                store.getInt("photoMotion:$name", 0) == 1,
            )
        }
    }

    fun save(context: Context, name: String) {
        val editor = prefs(context).edit()
        if (blur == 0) editor.remove("blur:$name") else editor.putInt("blur:$name", blur)
        if (opacity == 100) editor.remove("opacity:$name") else editor.putInt("opacity:$name", opacity)
        if (roundness == 0) editor.remove("roundness:$name") else editor.putInt("roundness:$name", roundness)
        if (brightness == 100) editor.remove("brightness:$name") else editor.putInt("brightness:$name", brightness)
        if (photoBlur == 0) editor.remove("photoBlur:$name") else editor.putInt("photoBlur:$name", photoBlur)
        if (tone == 0) editor.remove("tone:$name") else editor.putInt("tone:$name", tone)
        if (celestialMotion) editor.putInt("celestialMotion:$name", 1) else editor.remove("celestialMotion:$name")
        if (sceneryPhoto) editor.putInt("sceneryPhoto:$name", 1) else editor.remove("sceneryPhoto:$name")
        if (waterMotion) editor.putInt("waterMotion:$name", 1) else editor.remove("waterMotion:$name")
        if (photoMotion) editor.putInt("photoMotion:$name", 1) else editor.remove("photoMotion:$name")
        editor.apply()
    }

    // Shift the canvas toward either end of the same hue. Key labels stay untouched.
    fun toned(surface: Drawable): Drawable {
        if (tone == 0) return surface
        val tint = if (tone > 0) 0x00ffffff else 0
        val alpha = kotlin.math.abs(tone) * 178 / 100
        return surface.mutate().apply {
            colorFilter = android.graphics.PorterDuffColorFilter(
                tint or (alpha shl 24), android.graphics.PorterDuff.Mode.SRC_ATOP)
        }
    }

    fun readableInk(ink: Int, key: Int, deck: Int): Int {
        if (tone == 0) return ink
        val target = if (tone > 0) android.graphics.Color.WHITE else android.graphics.Color.BLACK
        val backdrop = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(deck, target, kotlin.math.abs(tone) * .007f), 255)
        val effective = ColorUtils.setAlphaComponent(key, android.graphics.Color.alpha(key) * opacity / 100)
        val background = ColorUtils.compositeColors(effective, backdrop)
        if (ColorUtils.calculateContrast(ink, background) >= 4.5) return ink
        return if (ColorUtils.calculateLuminance(background) > .179)
            android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }

    fun keyColor(base: Int, ink: Int): Int {
        if (tone == 0) return base
        val target = if (tone > 0) android.graphics.Color.WHITE else android.graphics.Color.BLACK
        val opaque = ColorUtils.setAlphaComponent(base, 255)
        val fg = ColorUtils.setAlphaComponent(ink, 255)
        var amount = kotlin.math.abs(tone) * .0045f
        while (amount > 0f) {
            // Float interpolation can round alpha down to 254. Contrast requires opaque input.
            val next = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(opaque, target, amount), 255)
            if (ColorUtils.calculateContrast(fg, next) >= 4.5) {
                return ColorUtils.setAlphaComponent(next, android.graphics.Color.alpha(base))
            }
            amount -= .05f
        }
        return base
    }

    fun backdrop(context: Context, surface: Drawable): Drawable {
        // Compose the historical photo brightness with the common tone in one filter.
        // Replacing one with the other would make old photos flash when leaving zero.
        val mix = kotlin.math.abs(tone) * .007f
        val scale = (brightness.coerceIn(0, 100) / 100f) * (1f - mix)
        val offset = if (tone > 0) 255f * mix else 0f
        if (scale == 1f) surface.mutate().clearColorFilter()
        else surface.mutate().colorFilter = android.graphics.ColorMatrixColorFilter(floatArrayOf(
            scale, 0f, 0f, 0f, offset,
            0f, scale, 0f, 0f, offset,
            0f, 0f, scale, 0f, offset,
            0f, 0f, 0f, 1f, 0f
        ))
        if (photoBlur == 0 || Build.VERSION.SDK_INT < 31) return surface
        return SoftSurface(surface, context.resources.displayMetrics.density * photoBlur * .16f, Shader.TileMode.CLAMP)
    }

    fun decorate(context: Context, surface: Drawable): Drawable {
        if (opacity < 100) surface.alpha = opacity * 255 / 100
        if (blur == 0 || Build.VERSION.SDK_INT < 31) return surface
        val radius = (context.resources.displayMetrics.density * MAX_BLUR_DP * blur / 100f).coerceAtLeast(.1f)
        return SoftSurface(surface, radius)
    }

    /** Record only the static background once. Key labels and press ripples draw separately. */
    @RequiresApi(31)
    private class SoftSurface(base: Drawable, radius: Float, edge: Shader.TileMode = Shader.TileMode.DECAL) : DrawableWrapper(base) {
        private val node = RenderNode("Keycap").apply {
            setRenderEffect(RenderEffect.createBlurEffect(radius, radius, edge))
        }

        override fun onBoundsChange(bounds: android.graphics.Rect) {
            super.onBoundsChange(bounds)
            node.discardDisplayList()
        }

        override fun draw(canvas: Canvas) {
            if (!canvas.isHardwareAccelerated || bounds.isEmpty) return super.draw(canvas)
            if (!node.hasDisplayList()) {
                node.setPosition(bounds.left, bounds.top, bounds.right, bounds.bottom)
                val recording = node.beginRecording()
                try {
                    recording.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
                    super.draw(recording)
                } finally {
                    node.endRecording()
                }
            }
            canvas.drawRenderNode(node)
        }
    }
}
