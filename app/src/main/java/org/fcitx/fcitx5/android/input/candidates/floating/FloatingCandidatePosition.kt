/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.floating

import kotlin.math.max

/** Pure placement policy for the floating candidate overlay. */
internal object FloatingCandidatePosition {
    data class Point(val x: Float, val y: Float)

    fun calculate(
        horizontal: Float,
        bottom: Float,
        top: Float,
        parentWidth: Float,
        parentHeight: Float,
        width: Float,
        height: Float,
        bottomInset: Int,
        rtl: Boolean
    ): Point? {
        if (parentWidth <= 0f || parentHeight <= 0f ||
            !parentWidth.isFinite() || !parentHeight.isFinite() || width < 0f || height < 0f
        ) return null

        val safeHorizontal = horizontal.takeIf(Float::isFinite) ?: 0f
        val safeBottom = bottom.takeIf(Float::isFinite) ?: parentHeight
        val safeTop = top.takeIf(Float::isFinite) ?: 0f
        val selfWidth = width.takeIf(Float::isFinite) ?: 0f
        val selfHeight = height.takeIf(Float::isFinite) ?: 0f

        // CandidatesView is added directly to the content FrameLayout with default START gravity.
        // In RTL its un-translated origin is at the right edge, so valid translations are negative.
        val rawX = if (rtl) {
            val rtlOffset = parentWidth - safeHorizontal
            if (rtlOffset + selfWidth > parentWidth) selfWidth - parentWidth else -rtlOffset
        } else {
            if (safeHorizontal + selfWidth > parentWidth) parentWidth - selfWidth else safeHorizontal
        }

        val bottomLimit = max(0f, parentHeight - bottomInset.coerceAtLeast(0))
        val bottomSpace = bottomLimit - safeBottom
        val rawY = if (safeBottom + selfHeight > bottomLimit && safeTop > bottomSpace)
            safeTop - selfHeight else safeBottom

        val maxX = max(0f, parentWidth - selfWidth)
        val maxY = max(0f, bottomLimit - selfHeight)
        val minX = if (rtl) -maxX else 0f
        val upperX = if (rtl) 0f else maxX
        return Point(
            rawX.coerceFinite(0f).coerceIn(minX, upperX),
            rawY.coerceFinite(maxY).coerceIn(0f, maxY)
        )
    }

    private fun Float.coerceFinite(fallback: Float) = if (isFinite()) this else fallback
}
