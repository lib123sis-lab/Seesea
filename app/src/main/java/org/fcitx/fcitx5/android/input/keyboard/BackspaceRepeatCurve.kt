/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * G35: 长按退格的加速度曲线。纯 Kotlin、无 Android / 时钟依赖，可直接在 JVM 单测里验证。
 *
 * 曲线从 [INITIAL_INTERVAL_MS] 指数衰减到 [MIN_INTERVAL_MS]，用 [RAMP_UP_MS] 毫秒走完全程，
 * 之后保持最快速度不再下降：
 *
 * ```
 * interval(t) = INITIAL * (MIN / INITIAL) ^ (t / RAMP_UP_MS)
 * ```
 *
 * - `t <= 0`（含负数、异常输入）返回 [INITIAL_INTERVAL_MS]；
 * - `t >= RAMP_UP_MS` 返回 [MIN_INTERVAL_MS]；
 * - 指数在区间内严格递减，而四舍五入是单调的，所以取整后仍满足「间隔随按住时间单调不增」。
 *
 * 按住超过 [WORD_DELETE_AFTER_MS] 后，重复循环改为每次删一个词（见 [countsWords]）。
 */
object BackspaceRepeatCurve {
    /** 刚按下时的重复间隔。 */
    const val INITIAL_INTERVAL_MS = 260L

    /** 按住足够久之后的最快重复间隔。 */
    const val MIN_INTERVAL_MS = 45L

    /** 从初始间隔走到最快间隔所需的按住时长。 */
    const val RAMP_UP_MS = 2000L

    /** 超过这个按住时长后，重复退格改为删词。 */
    const val WORD_DELETE_AFTER_MS = 900L

    /**
     * 返回按住 [heldMs] 毫秒时两次重复退格之间的间隔（毫秒）。
     *
     * 非法（负数）输入按「刚按下」处理，返回 [INITIAL_INTERVAL_MS]，不抛异常。
     */
    fun intervalMs(heldMs: Long): Long {
        if (heldMs <= 0L) return INITIAL_INTERVAL_MS
        if (heldMs >= RAMP_UP_MS) return MIN_INTERVAL_MS
        val progress = heldMs.toDouble() / RAMP_UP_MS.toDouble()
        val raw = INITIAL_INTERVAL_MS.toDouble() *
            (MIN_INTERVAL_MS.toDouble() / INITIAL_INTERVAL_MS.toDouble()).pow(progress)
        return raw.roundToLong().coerceIn(MIN_INTERVAL_MS, INITIAL_INTERVAL_MS)
    }

    /** 按住 [heldMs] 毫秒时，重复退格是否已经进入「删词」模式。 */
    fun countsWords(heldMs: Long): Boolean = heldMs >= WORD_DELETE_AFTER_MS

    /**
     * 按住 [heldMs] 毫秒期间会触发多少次重复删除：第一次在 [intervalMs] 之后，之后按曲线
     * 逐渐变快，直到累计时长耗尽 [heldMs]。
     *
     * [countsWords] 只是把当前所处的模式告诉调用方（[countsWords]）；删除的**次数**与模式无关，
     * 删词只改变每次删掉多少文本，不改变循环节拍。
     */
    fun deletionsFor(heldMs: Long, countsWords: Boolean): Int {
        if (heldMs <= 0L) return 0
        var elapsed = 0L
        var count = 0
        while (elapsed < heldMs) {
            val step = intervalMs(elapsed)
            if (step <= 0L) break
            elapsed += step
            if (elapsed > heldMs) break
            count++
        }
        return count
    }
}
