/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ContrastCheck
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * M-56 (§18): the keycap palette of a user-created photo theme.
 *
 * The cropped photo itself stays the keyboard backdrop. This object only derives the keycap tint,
 * key text, accent and candidate-bar colours from its pixels:
 *
 * - The photo is sampled down before this runs; the palette itself is pure Kotlin/JVM so the same
 *   values can be asserted by unit tests (no `android.graphics` dependency).
 * - Normal photos keep the 55 % keycap depth requested by M-56. Text contrast always wins: when a
 *   light/dark photo would make the 55 % keycap unreadable, the fill is made more opaque in steps.
 * - A photo with no usable pixels (all transparent), or an almost pure black/white photo, falls
 *   back to a neutral palette instead of producing invisible keys or text.
 */
internal object CustomThemePalette {

    /** Same keycap depth as the photo presets (M-56 "浅一点"). */
    private const val NORMAL_KEY_ALPHA = 0x8c

    /** WCAG large-text threshold: key legends are display text, not body copy. */
    private const val MIN_KEY_CONTRAST = 3.0

    /** WCAG AA for the candidate bar, which users read while typing. */
    private const val MIN_CANDIDATE_CONTRAST = 4.5

    private val INK = 0xff11151a.toInt()
    private val PAPER = 0xfff7f9fc.toInt()
    private val FALLBACK_ACCENT = 0xff5e97f6.toInt()
    private val DEFAULT_BASE = 0xff7b8794.toInt()

    data class Variant(
        val dark: Boolean,
        val keyBackground: Int,
        val keyText: Int,
        val altKeyBackground: Int,
        val altKeyText: Int,
        val accentBackground: Int,
        val accentText: Int,
        val barColor: Int,
        val candidateText: Int,
        val candidateLabel: Int,
        val candidateComment: Int,
        val spaceBar: Int,
        val popupBackground: Int,
        val popupText: Int,
        val divider: Int,
        val clipboardEntry: Int,
        val keyPressHighlight: Int,
        val keyShadow: Int,
        val keyboardColor: Int
    )

    data class Result(
        val light: Variant,
        val dark: Variant,
        val fallback: Boolean
    ) {
        fun variant(darkVariant: Boolean): Variant = if (darkVariant) dark else light
    }

    /**
     * [source] is ARGB pixels of the cropped photo. The caller may pass any resolution; only the
     * colour statistics are used.
     */
    fun derive(source: IntArray): Result {
        val opaque = source.filter { alpha(it) >= 0x80 }
        if (opaque.isEmpty()) return fallback()

        // Keep the real darkest/brightest 5 % as reference backdrops for the contrast check; the
        // average below ignores those extremes so a large black border cannot wash out the hue.
        val sorted = opaque.sortedBy(::luminance)
        val darkRef = sorted[(sorted.lastIndex * 5) / 100]
        val lightRef = sorted[(sorted.lastIndex * 95) / 100]

        val usable = opaque.filter { luminance(it) in 0.08..0.92 }
        if (usable.size < max(8, opaque.size / 20)) return fallback()

        val base = average(usable)
        if (luminance(base) < 0.04 || luminance(base) > 0.96) return fallback()

        val chroma = chroma(base)
        val tint = if (chroma < 0.06) DEFAULT_BASE else base
        return Result(
            light = buildVariant(
                dark = false,
                tint = tint,
                darkRef = darkRef,
                lightRef = lightRef
            ),
            dark = buildVariant(
                dark = true,
                tint = tint,
                darkRef = darkRef,
                lightRef = lightRef
            ),
            fallback = false
        )
    }

    /** Neutral fallback for unreadable/pure-black/pure-white sources or a decoding failure. */
    fun fallback(): Result {
        val darkRef = 0xff252a31.toInt()
        val lightRef = 0xffeef2f7.toInt()
        return Result(
            light = buildVariant(false, DEFAULT_BASE, darkRef, lightRef),
            dark = buildVariant(true, DEFAULT_BASE, darkRef, lightRef),
            fallback = true
        )
    }

    /** Copy every derived colour onto the existing custom theme, preserving name/background. */
    fun applyTo(theme: Theme.Custom, variant: Variant): Theme.Custom = theme.copy(
        barColor = variant.barColor,
        keyboardColor = variant.keyboardColor,
        keyBackgroundColor = variant.keyBackground,
        keyTextColor = variant.keyText,
        candidateTextColor = variant.candidateText,
        candidateLabelColor = variant.candidateLabel,
        candidateCommentColor = variant.candidateComment,
        altKeyBackgroundColor = variant.altKeyBackground,
        altKeyTextColor = variant.altKeyText,
        accentKeyBackgroundColor = variant.accentBackground,
        accentKeyTextColor = variant.accentText,
        keyPressHighlightColor = variant.keyPressHighlight,
        keyShadowColor = variant.keyShadow,
        popupBackgroundColor = variant.popupBackground,
        popupTextColor = variant.popupText,
        spaceBarColor = variant.spaceBar,
        dividerColor = variant.divider,
        clipboardEntryColor = variant.clipboardEntry,
        genericActiveBackgroundColor = variant.accentBackground,
        genericActiveForegroundColor = variant.accentText
    )

    private fun buildVariant(
        dark: Boolean,
        tint: Int,
        darkRef: Int,
        lightRef: Int
    ): Variant {
        val keyRgb = if (dark) blend(0xff0b0f14.toInt(), tint, 0.35f)
        else blend(0xffffffff.toInt(), tint, 0.30f)
        val (keyBackground, keyText) = readableFill(keyRgb, darkRef, lightRef, NORMAL_KEY_ALPHA)
        val keyAlpha = alpha(keyBackground)

        val accent = accentColor(tint)
        val accentText = bestText(accent)

        val barRgb = if (dark) blend(0xff0b0f14.toInt(), tint, 0.30f)
        else blend(0xffffffff.toInt(), tint, 0.12f)
        val (barColor, candidateText) = readableBar(barRgb, darkRef, lightRef)

        val surface = if (dark) blend(0xff0b0f14.toInt(), tint, 0.18f)
        else blend(0xffffffff.toInt(), tint, 0.08f)
        val surfaceText = bestText(surface)

        return Variant(
            dark = dark,
            keyBackground = keyBackground,
            keyText = keyText,
            altKeyBackground = withAlpha(keyBackground, min(keyAlpha, 0x66)),
            altKeyText = keyText,
            accentBackground = accent,
            accentText = accentText,
            barColor = barColor,
            candidateText = candidateText,
            candidateLabel = withAlpha(candidateText, 0xe6),
            candidateComment = withAlpha(candidateText, 0xb3),
            spaceBar = keyBackground,
            popupBackground = surface,
            popupText = surfaceText,
            divider = withAlpha(candidateText, 0x33),
            clipboardEntry = keyBackground,
            keyPressHighlight = withAlpha(if (dark) 0xffffffff.toInt() else 0xff000000.toInt(), 0x33),
            keyShadow = withAlpha(if (dark) 0xffffffff.toInt() else 0xff000000.toInt(), 0x40),
            keyboardColor = surface
        )
    }

    /**
     * Start at the shared 55 % keycap depth. If either the darkest or brightest part of the photo
     * leaves less than 3:1 text contrast, increase opacity until the legend is readable again.
     */
    private fun readableFill(
        rgb: Int,
        darkRef: Int,
        lightRef: Int,
        preferredAlpha: Int
    ): Pair<Int, Int> {
        var a = preferredAlpha
        while (true) {
            val black = worstContrast(INK, darkRef, lightRef, rgb, a)
            val white = worstContrast(PAPER, darkRef, lightRef, rgb, a)
            val text = if (black >= white) INK else PAPER
            val worst = max(black, white)
            if (worst >= MIN_KEY_CONTRAST || a == 0xff) {
                return withAlpha(rgb, a) to text
            }
            a = min(0xff, a + 0x18)
        }
    }

    /** Candidate text is body-size; it stays readable even over an extreme photo. */
    private fun readableBar(
        rgb: Int,
        darkRef: Int,
        lightRef: Int
    ): Pair<Int, Int> {
        var a = 0xcc
        while (true) {
            val black = worstContrast(INK, darkRef, lightRef, rgb, a)
            val white = worstContrast(PAPER, darkRef, lightRef, rgb, a)
            val text = if (black >= white) INK else PAPER
            val worst = max(black, white)
            if (worst >= MIN_CANDIDATE_CONTRAST || a == 0xff) {
                return withAlpha(rgb, a) to text
            }
            a = min(0xff, a + 0x10)
        }
    }

    private fun worstContrast(text: Int, darkRef: Int, lightRef: Int, rgb: Int, fillAlpha: Int) =
        min(
            ContrastCheck.ratio(text, composite(darkRef, rgb, fillAlpha)),
            ContrastCheck.ratio(text, composite(lightRef, rgb, fillAlpha))
        )

    private fun bestText(background: Int): Int {
        val black = ContrastCheck.ratio(INK, background)
        val white = ContrastCheck.ratio(PAPER, background)
        return if (black >= white) INK else PAPER
    }

    private fun accentColor(base: Int): Int {
        if (chroma(base) < 0.10) return FALLBACK_ACCENT
        val l = luminance(base)
        val adjusted = when {
            l < 0.18 -> blend(base, 0xffffffff.toInt(), 0.30f)
            l > 0.75 -> blend(base, 0xff000000.toInt(), 0.25f)
            else -> base
        }
        val adjustedLuminance = luminance(adjusted)
        if (adjustedLuminance < 0.12 || adjustedLuminance > 0.82) return FALLBACK_ACCENT
        return withAlpha(adjusted, 0xff)
    }

    private fun average(pixels: List<Int>): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        for (pixel in pixels) {
            r += red(pixel)
            g += green(pixel)
            b += blue(pixel)
        }
        val count = pixels.size
        return argb(0xff, (r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    }

    private fun composite(background: Int, overlay: Int, overlayAlpha: Int): Int {
        val ratio = overlayAlpha / 255f
        return argb(
            0xff,
            lerp(red(background), red(overlay), ratio),
            lerp(green(background), green(overlay), ratio),
            lerp(blue(background), blue(overlay), ratio)
        )
    }

    private fun blend(base: Int, overlay: Int, overlayAlpha: Float): Int {
        val a = overlayAlpha.coerceIn(0f, 1f)
        return argb(
            0xff,
            lerp(red(base), red(overlay), a),
            lerp(green(base), green(overlay), a),
            lerp(blue(base), blue(overlay), a)
        )
    }

    private fun lerp(from: Int, to: Int, ratio: Float) =
        (from + (to - from) * ratio).roundToInt().coerceIn(0, 255)

    private fun chroma(color: Int): Double {
        val max = max(red(color), max(green(color), blue(color)))
        val min = min(red(color), min(green(color), blue(color)))
        return (max - min) / 255.0
    }

    private fun luminance(color: Int): Double {
        val r = linearize(red(color))
        val g = linearize(green(color))
        val b = linearize(blue(color))
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearize(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun alpha(color: Int) = (color ushr 24) and 0xff
    private fun red(color: Int) = (color shr 16) and 0xff
    private fun green(color: Int) = (color shr 8) and 0xff
    private fun blue(color: Int) = color and 0xff

    private fun withAlpha(color: Int, alpha: Int) =
        (color and 0x00ffffff) or (alpha.coerceIn(0, 255) shl 24)

    private fun argb(alpha: Int, red: Int, green: Int, blue: Int) =
        (alpha.coerceIn(0, 255) shl 24) or
            (red.coerceIn(0, 255) shl 16) or
            (green.coerceIn(0, 255) shl 8) or
            blue.coerceIn(0, 255)
}
