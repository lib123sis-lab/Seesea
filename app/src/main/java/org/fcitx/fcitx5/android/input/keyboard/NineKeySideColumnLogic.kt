// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.view.View
import org.fcitx.fcitx5.android.data.ranking.UsageDecay
import kotlin.math.abs

/**
 * Pure policy helpers for [NineKeySideColumn], kept outside the View so JVM tests can cover the
 * idle-slot ordering and the width levels without an Android runtime.
 */
internal object NineKeySideColumnLogic {

    val WIDTH_LEVELS_DP = intArrayOf(48, 52, 56)

    /** Item 二.9: tapping the same letter again clears the `def` filter. */
    fun nextLetterFilter(current: Char?, letter: Char): Char? =
        if (current == letter) null else letter

    /**
     * #42/#43: the three most used punctuation keep the top slots, and the most recently used
     * symbol always keeps the fourth one. Without a recent symbol the fourth default falls in.
     * The sort is stable, so equal usage keeps the shipped order.
     */
    fun idleItems(
        defaults: List<String>,
        usageOf: (String) -> Int,
        recent: String?,
    ): List<String> = idleItems(defaults, usageOf, { 0L }, recent, 0L)

    /**
     * 与文字候选共用一套衰减（[UsageDecay]）：次数 × 30 天半衰，稳定排序。
     * 没有时间戳的老数据等价于旧行为（纯计数排序）。
     */
    fun idleItems(
        defaults: List<String>,
        usageOf: (String) -> Int,
        lastUsedOf: (String) -> Long,
        recent: String?,
        nowMs: Long,
    ): List<String> {
        if (defaults.isEmpty()) return emptyList()
        val ordered = UsageDecay.order(
            defaults,
            countOf = { usageOf(it).toDouble() },
            lastUsedOf = lastUsedOf,
            nowMs = nowMs,
        )
        val recentKey = recent?.takeIf { it.isNotEmpty() }
        val top = if (recentKey == null) {
            ordered.take(3)
        } else {
            ordered.filter { it != recentKey }.take(3)
        }
        val result = top.toMutableList()
        val fourth = recentKey ?: ordered.firstOrNull { it !in top } ?: ordered.lastOrNull()
        if (fourth != null && fourth !in result) result += fourth
        return result
    }

    /**
     * M-26：一屏 4 项时每项的高度（整除，保证 4 项之和正好等于栏高）。栏高未知时返回 null，
     * 调用方等测量完成后再算。
     */
    fun idleSlotHeight(columnHeight: Int, visibleSlots: Int = 4): Int? {
        if (columnHeight <= 0 || visibleSlots <= 0) return null
        return columnHeight / visibleSlots
    }

    /**
     * M-26：滚动 [scrollY] 后仍落在可见区域里的 [visibleSlots] 项（上沿可能露出半截）。
     * 用来断言「滚动 0 位 → ' ; " ……」和「滚动后点到的是被点的那个符号」（点击回调绑定
     * 自己的符号，这里只验证视觉映射不串位）。
     */
    fun visibleIdleSymbols(
        symbols: List<String>,
        scrollY: Int,
        slotHeight: Int,
        visibleSlots: Int = 4,
    ): List<String> {
        if (slotHeight <= 0 || visibleSlots <= 0) return emptyList()
        val first = (scrollY / slotHeight).coerceAtLeast(0)
        return symbols.drop(first).take(visibleSlots)
    }

    /** #183: without an explicit stored level, larger system fonts widen the column so the
     * three-char readings and the four punctuation slots keep their breathing room. */
    fun widthForFontScale(fontScale: Float, storedDp: Int = 0): Int {
        if (storedDp > 0) return widthLevelDp(storedDp)
        return when {
            fontScale >= 1.3f -> 56
            fontScale >= 1.15f -> 52
            else -> 48
        }
    }

    /** Snap an arbitrary stored value to one of 48/52/56dp (nearest level, default 48). */
    fun widthLevelDp(stored: Int): Int {
        val level = stored.coerceIn(WIDTH_LEVELS_DP.first(), WIDTH_LEVELS_DP.last())
        return WIDTH_LEVELS_DP.minByOrNull { abs(it - level) } ?: WIDTH_LEVELS_DP.first()
    }
}
