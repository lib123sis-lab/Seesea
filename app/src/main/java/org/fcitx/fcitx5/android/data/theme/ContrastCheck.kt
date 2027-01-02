/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.theme

/**
 * WCAG 2.x 对比度计算，纯 JVM 实现（不依赖 android.graphics.Color），
 * 可以直接在 `testDebugUnitTest` 里验证。
 *
 * 相对亮度按 WCAG 定义对 sRGB 通道做线性化：
 * `c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ^ 2.4`，
 * `L = 0.2126R + 0.7152G + 0.0722B`；
 * 对比度 `(Lmax + 0.05) / (Lmin + 0.05)`，范围 1.0–21.0。
 *
 * 约定：ARGB 里的 alpha 被**忽略**，每个颜色都按不透明色参与计算。
 * 候选条背景由主题不透明色绘制，半透明前景/背景无法仅凭两个 int 推断
 * 最终叠加结果，因此这里不做 alpha 合成，避免给出误导性的比值。
 */
object ContrastCheck {

    /** 普通正文的 WCAG AA 阈值。 */
    const val AA_NORMAL = 4.5

    /** 两色的 WCAG 对比度，1.0（完全相同）– 21.0（纯黑对纯白）。 */
    fun ratio(foreground: Int, background: Int): Double {
        val fg = relativeLuminance(foreground)
        val bg = relativeLuminance(background)
        val lighter = maxOf(fg, bg)
        val darker = minOf(fg, bg)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /** 对比度是否达到 [min]；默认使用 WCAG AA 的 4.5:1。 */
    fun isReadable(
        foreground: Int,
        background: Int,
        min: Double = AA_NORMAL
    ): Boolean = ratio(foreground, background) >= min

    /** Interpolate the RGB channels without changing the surface opacity. */
    internal fun mix(base: Int, tint: Int, percent: Int): Int {
        fun channel(shift: Int): Int {
            val x = base ushr shift and 255
            val y = tint ushr shift and 255
            return (x * (100 - percent) + y * percent) / 100
        }
        return (base and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Keep the selected hue as far as contrast allows on a light or dark surface. */
    internal fun readableTint(primary: Int, surface: Int): Int {
        val seed = primary or -0x1000000
        val pole = if (relativeLuminance(surface) > .179) -0x1000000 else -1
        for (step in 0..95 step 5) {
            val color = mix(seed, pole, step)
            if (isReadable(color, surface)) return color
        }
        return pole
    }

    private fun relativeLuminance(color: Int): Double {
        // 只用 RGB 分量：alpha 被有意忽略，见类注释。
        val r = linearize((color shr 16) and 0xFF)
        val g = linearize((color shr 8) and 0xFF)
        val b = linearize(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearize(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
}
