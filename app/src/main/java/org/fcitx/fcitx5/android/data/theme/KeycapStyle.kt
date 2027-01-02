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
    val waterMotion: Boolean = false, val photoMotion: Boolean = false,
    val tints: List<ThemeTint> = emptyList(), val glass: Boolean = true,
    val primaryColorIndex: Int = -1, val profile: KeycapProfile = KeycapProfile.DEFAULT,
    val capOptions: Int = 0) {
    // Two independent flags per material. Switching material keeps its previous choices.
    private fun optionMask(index: Int): Int {
        require(index in 0..1)
        return if (profile == KeycapProfile.DEFAULT) 0 else 1 shl (2 * (profile.id - 1) + index)
    }

    fun option(index: Int) = capOptions and optionMask(index) != 0

    fun withOption(index: Int, second: Boolean): KeycapStyle {
        val mask = optionMask(index)
        return copy(capOptions = if (second) capOptions or mask else capOptions and mask.inv())
    }

    val circle get() = profile == KeycapProfile.ROUND && !option(0)
    val cornerLegend get() = profile == KeycapProfile.MECHANICAL && !option(1)
    val gentle get() = profile == KeycapProfile.ROUND && option(1)
    val pressScale get() = when {
        gentle -> .965f
        profile == KeycapProfile.MECHANICAL && option(0) -> .99f
        profile == KeycapProfile.SOFT && option(0) -> .925f
        else -> profile.pressedScale
    }

    fun sample(context: Context, color: Int): Drawable {
        val density = context.resources.displayMetrics.density
        val radius = density * when {
            roundness > 0 -> .24f * roundness
            profile == KeycapProfile.DEFAULT && glass -> 8f
            else -> profile.radiusDp
        }
        return decorate(context, profile.surface(color, radius, 0, 0, density, this, glass))
    }

    private val hasTints = tints.any { it.shade != 0 || it.rich != 0 }

    companion object {
        const val MIN_OPACITY = 0
        const val MIN_BRIGHTNESS = 0
        const val MAX_BRIGHTNESS = 150
        private const val MAX_TINTS = 4
        private const val STATE_HEADER = 12
        private const val MAX_BLUR_DP = 3f
        private fun prefs(context: Context) = context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE)

        // A non-opaque colour is the end marker. No separate count or allocations for untouched themes.
        private inline fun readTints(value: (Int, Int) -> Int): List<ThemeTint> {
            if (value(0, 0) !in -16777216..-1) return emptyList()
            return buildList {
                for (i in 0 until MAX_TINTS) {
                    val color = value(i, 0)
                    if (color !in -16777216..-1) break
                    add(ThemeTint(color, value(i, 1).coerceIn(-100, 100), value(i, 2).coerceIn(-100, 100)))
                }
            }
        }

        fun fromState(values: IntArray): KeycapStyle {
            val palette = readTints { index, field ->
                val offset = STATE_HEADER + index * 3
                if (offset + 2 < values.size) values[offset + field] else 0
            }
            // Previous drafts ended after the last (color, shade, rich) triple.
            val primary = values.getOrNull(STATE_HEADER + palette.size * 3)
            // Slot 7 was formerly a nonnegative switch. Old material-only drafts
            // are exactly the low two bits. Slot 10 remains reserved for legacy blur.
            val cap = -(values.getOrNull(7)?.takeIf { it in -255..-1 } ?: 0)
            return KeycapStyle(
                (values.getOrNull(0) ?: 0).coerceIn(0, 100),
                (values.getOrNull(1) ?: 100).coerceIn(MIN_OPACITY, 100),
                (values.getOrNull(2) ?: 0).coerceIn(0, 100),
                (values.getOrNull(3) ?: 100).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
                (values.getOrNull(4) ?: 0).coerceIn(0, 100),
                (values.getOrNull(5) ?: 0).coerceIn(-100, 100),
                values.getOrNull(6) == 1,
                values.getOrNull(8) == 1, values.getOrNull(9) == 1,
                palette,
                (values.getOrNull(11) ?: 1) == 1,
                primary?.takeIf { it in palette.indices } ?: -1,
                KeycapProfile.fromId(cap and 3), cap ushr 2,
            )
        }

        fun read(context: Context, name: String): KeycapStyle {
            val store = prefs(context)
            val palette = readTints { index, field ->
                val prefix = when (field) { 0 -> "tintColor"; 1 -> "tintShade"; else -> "tintRich" }
                store.getInt("$prefix$index:$name", 0)
            }
            return KeycapStyle(
                store.getInt("blur:$name", 0).coerceIn(0, 100),
                store.getInt("opacity:$name", 100).coerceIn(MIN_OPACITY, 100),
                store.getInt("roundness:$name", 0).coerceIn(0, 100),
                store.getInt("brightness:$name", 100).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
                store.getInt("photoBlur:$name", 0).coerceIn(0, 100),
                store.getInt("tone:$name", 0).coerceIn(-100, 100),
                store.getInt("celestialMotion:$name", 0) == 1,
                store.getInt("waterMotion:$name", 0) == 1,
                store.getInt("photoMotion:$name", 0) == 1,
                palette,
                when (store.getInt("glass:$name", -1)) {
                    0 -> false
                    1 -> true
                    else -> ThemeManager.prefs.glassEnabled.getValue()
                },
                store.getInt("primaryColorIndex:$name", -1).takeIf { it in palette.indices } ?: -1,
                KeycapProfile.fromId(store.getInt("profile:$name", 0)),
                store.getInt("capOptions:$name", 0).takeIf { it in 0..63 } ?: 0,
            )
        }
    }

    private val savedBrightness get() = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)

    fun toState(): IntArray {
        val count = tints.size.coerceAtMost(MAX_TINTS)
        // Negative ids in slot 7 cannot collide with the retired 0/1 selector.
        val values = intArrayOf(blur, opacity, roundness, savedBrightness, photoBlur, tone,
            if (celestialMotion) 1 else 0, -(profile.id or (capOptions shl 2)), if (waterMotion) 1 else 0,
            if (photoMotion) 1 else 0, 0,
            if (glass) 1 else 0).copyOf(STATE_HEADER + count * 3 + 1)
        for (index in 0 until count) {
            val offset = STATE_HEADER + index * 3
            val tint = tints[index]
            values[offset] = tint.color
            values[offset + 1] = tint.shade
            values[offset + 2] = tint.rich
        }
        values[values.lastIndex] = primaryColorIndex.takeIf { it in 0 until count } ?: -1
        return values
    }

    fun save(context: Context, name: String) {
        val editor = prefs(context).edit()
        if (blur == 0) editor.remove("blur:$name") else editor.putInt("blur:$name", blur)
        if (opacity == 100) editor.remove("opacity:$name") else editor.putInt("opacity:$name", opacity)
        if (roundness == 0) editor.remove("roundness:$name") else editor.putInt("roundness:$name", roundness)
        if (savedBrightness == 100) editor.remove("brightness:$name") else editor.putInt("brightness:$name", savedBrightness)
        if (photoBlur == 0) editor.remove("photoBlur:$name") else editor.putInt("photoBlur:$name", photoBlur)
        if (tone == 0) editor.remove("tone:$name") else editor.putInt("tone:$name", tone)
        if (celestialMotion) editor.putInt("celestialMotion:$name", 1) else editor.remove("celestialMotion:$name")
        editor.remove("sceneryPhoto:$name")
        if (waterMotion) editor.putInt("waterMotion:$name", 1) else editor.remove("waterMotion:$name")
        if (photoMotion) editor.putInt("photoMotion:$name", 1) else editor.remove("photoMotion:$name")
        editor.putInt("glass:$name", if (glass) 1 else 0)
        editor.remove("glassBlur:$name")
        if (profile == KeycapProfile.DEFAULT) editor.remove("profile:$name")
        else editor.putInt("profile:$name", profile.id)
        if (capOptions == 0) editor.remove("capOptions:$name")
        else editor.putInt("capOptions:$name", capOptions)
        val hasPrimary = primaryColorIndex in 0 until minOf(MAX_TINTS, tints.size)
        if (hasPrimary) editor.putInt("primaryColorIndex:$name", primaryColorIndex)
        else editor.remove("primaryColorIndex:$name")
        for (index in 0 until MAX_TINTS) {
            val tint = if (hasTints || hasPrimary) tints.getOrNull(index) else null
            if (tint == null) {
                editor.remove("tintColor$index:$name").remove("tintShade$index:$name").remove("tintRich$index:$name")
            } else {
                editor.putInt("tintColor$index:$name", tint.color or (0xff shl 24))
                editor.putInt("tintShade$index:$name", tint.shade.coerceIn(-100, 100))
                editor.putInt("tintRich$index:$name", tint.rich.coerceIn(-100, 100))
            }
        }
        editor.apply()
    }

    // Only one backdrop pass per frame. Above 100, compress highlights toward white to avoid clipping.
    val backdropDimAlpha: Int
        get() = ((100 - brightness.coerceIn(MIN_BRIGHTNESS, 100)) * 255 + 50) / 100

    val backdropLiftAlpha: Int
        get() {
            val level = brightness.coerceIn(100, MAX_BRIGHTNESS)
            return ((level - 100) * 255 + level / 2) / level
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

    val primaryColor = tints.getOrNull(primaryColorIndex)?.adjustedColor()

    // Contrast is measured on the final opaque surface, not on the drawable itself.
    // Float interpolation of two opaque alphas can truncate to 254 (e.g. 70% brightness).
    internal fun visibleSurface(key: Int, deck: Int, dimDeck: Boolean): Int {
        val alpha = (key ushr 24) * opacity / 100
        if (alpha == 255) return key
        val backdrop = if (tone == 0) deck else ColorUtils.blendARGB(
            deck, if (tone > 0) android.graphics.Color.WHITE else android.graphics.Color.BLACK,
            kotlin.math.abs(tone) * .007f)
        val light = if (dimDeck) 255 - backdropDimAlpha else 255
        val lift = if (dimDeck) backdropLiftAlpha else 0
        if (alpha == 0 && light == 255 && lift == 0) return backdrop or -0x1000000
        // Apply brightness to the deck only, then composite the key on top.
        fun channel(shift: Int): Int {
            val dimmed = (backdrop ushr shift and 255) * light / 255
            val base = dimmed + (255 - dimmed) * lift / 255
            val cap = key ushr shift and 255
            return (base * (255 - alpha) + cap * alpha) / 255
        }
        return -0x1000000 or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    fun readableInk(ink: Int, key: Int, deck: Int, accent: Boolean = false, dimDeck: Boolean = false): Int {
        if (profile == KeycapProfile.DEFAULT && (!dimDeck || brightness == 100) && tone == 0 && (!accent || (primaryColor == null && opacity == 100))) return ink
        val background = visibleSurface(key, deck, dimDeck)
        if (ColorUtils.calculateContrast(ink, background) >= 4.5) return ink
        return if (ColorUtils.calculateLuminance(background) > .179)
            android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }

    fun keyColor(base: Int, ink: Int, accent: Boolean = false): Int {
        if (accent && primaryColor != null) {
            return base.withAccent(primaryColor)
        }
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
        val level = brightness.coerceIn(0, 100) / 100f
        val scale = level * (1f - mix)
        val offset = if (tone > 0) 255f * mix * level else 0f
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

    /** Apply opacity only to the cap. Its text, icon and hit area belong to the parent key. */
    fun decorate(context: Context, surface: Drawable, glassFill: Int? = null): Drawable {
        if (opacity == 0) return android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        if (opacity < 100) surface.alpha = opacity * 255 / 100
        // LayerDrawable.setAlpha also resets the base. Keep the glass tint continuous up to 100%.
        if (glassFill != null && surface is android.graphics.drawable.LayerDrawable) {
            surface.getDrawable(0).alpha = glassFill * opacity / 100
        }
        if (!glass || blur == 0 || Build.VERSION.SDK_INT < 31) return surface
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
