/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.ranking

/** Recent emoji and symbols have their own ordering, independent of typed candidates. */
internal object UsageDecay {
    const val HALF_LIFE_DAYS: Double = 30.0

    private const val DAY_MS = 86_400_000.0

    /**
     * 衰减后的使用强度。
     *
     * - 计数非正 / 非有限 → 0；
     * - 没有时间戳（老数据只有计数）或时间在未来 → 按未衰减的计数算，避免把老记录清零；
     * - 其余按半衰期指数衰减。
     */
    fun score(count: Double, lastUsedAtMs: Long, nowMs: Long): Double {
        if (!count.isFinite() || count <= 0.0) return 0.0
        if (lastUsedAtMs <= 0L || nowMs <= lastUsedAtMs) return count
        val ageDays = (nowMs - lastUsedAtMs) / DAY_MS
        return count * Math.pow(0.5, ageDays / HALF_LIFE_DAYS)
    }

    /**
     * 稳定降序：强度高的在前，强度相同保持传入顺序（候选条的「抖动」比排序更糟）。
     * 传入顺序应当是默认展示顺序，这样没有历史时结果与默认完全一致。
     */
    fun <T> order(
        items: List<T>,
        countOf: (T) -> Double,
        lastUsedOf: (T) -> Long,
        nowMs: Long,
    ): List<T> = items.sortedWith(
        compareByDescending<T> { score(countOf(it), lastUsedOf(it), nowMs) }
    )
}
