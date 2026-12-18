/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.ranking

/**
 * 表情 / 符号的「使用强度」，与文字候选的记忆衰减共用同一套参数。
 *
 * 文字候选由 [UserCandidateRanker.boost] 处理：`count * 0.5^(ageDays / DECAY_HALF_LIFE_DAYS)`，
 * 最近一次使用再加一项更快的 recency。表情和符号没有读音、没有 code，也不需要那项 recency
 * （「最近用过的符号」在原逻辑里另有专门槽位），所以这里只保留计数衰减，半衰期直接复用
 * [UserCandidateRanker.DECAY_HALF_LIFE_DAYS]，保证三处调参不会漂移。
 *
 * 纯 JVM：没有 Context、没有 prefs，调用方负责把 `(次数, 上次使用时间)` 取出来。
 */
internal object UsageDecay {

    /** 与文字候选完全一致：30 天掉一半。 */
    const val HALF_LIFE_DAYS: Double = UserCandidateRanker.DECAY_HALF_LIFE_DAYS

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
