/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * PLAN3 #20: how many candidate chips a strip of a given width can actually show.
 *
 * The horizontal strip is a `FlexboxLayoutManager` row: chips past the right edge are laid out but
 * invisible, so a wide phone could publish 24 local chips and still show only a handful of them —
 * while the engine candidates behind them never get a slot. The component asks this object for a
 * budget and slices the engine page by the same number.
 *
 * Pure and integer-only so it can be tested on the JVM.
 */
internal object CandidateStripCapacity {

    /**
     * Item 121 raised the chip's minimum width to 48dp; add the normal ~8dp horizontal padding on
     * each side. Font scale >=1.3 or a narrow screen changes the padding slightly, so this stays a
     * conservative average rather than a per-chip measurement.
     */
    const val MIN_CHIP_WIDTH_DP = 64

    /**
     * v0.5.8：`@` 后缀 chip 的实测占位。AutoFillWidth 会把 chip 撑开，按 64dp 估算会在
     * 1216px 屏上得到 3，而第 3 个其实落在右缘之外被裁掉。按 90dp 估算，一页最多 2 个，
     * 两个 chip 各占半行、文字不被截断，剩余 6 个由翻页完整覆盖。
     */
    // 56dp：首页一行放三枚后缀（qq.com / gmail.com / 163.com），再窄会截断域名。
    const val EMAIL_CHIP_WIDTH_DP = 56

    /** Item 113: room kept on the right of the strip for the "…"/page affordance. */
    const val TRAILING_RESERVE_DP = 16

    /**
     * @param availableWidthPx measured width of the strip; `<= 0` before the first layout pass
     * @param minChipWidthPx minimum width one chip occupies, divider included
     * @param max upper bound (the local candidate table caps at
     *   the engine capacity)
     * @param reservedWidthPx width kept free for the trailing "…"/page affordance
     */
    fun capacity(
        availableWidthPx: Int,
        minChipWidthPx: Int,
        max: Int,
        reservedWidthPx: Int = 0
    ): Int {
        if (max <= 0) return 0
        if (minChipWidthPx <= 0) return max
        // Before the first layout pass there is no measured width: assume the upper bound.
        if (availableWidthPx <= 0) return max
        val usableWidth = (availableWidthPx - reservedWidthPx.coerceAtLeast(0))
            .coerceAtLeast(minChipWidthPx)
        return (usableWidth / minChipWidthPx).coerceIn(1, max)
    }
}
