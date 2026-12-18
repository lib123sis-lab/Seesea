/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import kotlin.math.abs

/**
 * G22「滑行输入」纯几何 + 词典匹配内核。
 *
 * 输入是一条手指轨迹（按顺序采样到的屏幕坐标点）和 26 键的几何信息，输出轨迹依次经过的
 * 字母串，再用「子序列约束」从词典里挑候选词。这里不接触 Android、不读写 View、
 * 不发送按键，所有函数都是纯函数，方便在 JVM unit test 里直接验证。
 *
 */
object SwipeDecoder {

    /** 26 键中的一个键。按实际宽高命中，兼容旧的方形键位。 */
    data class Key(
        val letter: Char,
        val cx: Float,
        val cy: Float,
        val halfWidth: Float,
        val halfHeight: Float = halfWidth
    )

    /**
     * 把轨迹点按顺序做命中测试，返回轨迹依次经过的字母（小写）。
     *
     * - 只有落在某个键矩形内（`|x-cx| <= halfWidth && |y-cy| <= halfHeight`）的点才算命中；
     * - 相邻重复字母折叠：手指在同一键内抖动只记一次；
     * - 未命中任何键的点直接忽略；
     * - 没有任何命中时返回空串。
     */
    fun lettersFor(points: List<Pair<Float, Float>>, keys: List<Key>): String {
        if (points.isEmpty() || keys.isEmpty()) return ""
        val out = StringBuilder()
        for ((x, y) in points) {
            val letter = keys.firstOrNull { key ->
                abs(x - key.cx) <= key.halfWidth && abs(y - key.cy) <= key.halfHeight
            }?.letter?.lowercaseChar() ?: continue
            if (out.isEmpty() || out.last() != letter) out.append(letter)
        }
        return out.toString()
    }

    /**
     * 把 [trace] 当作「候选词必须按顺序包含这些字母」的子序列约束，从 [dictionary]
     * 里挑候选。
     *
     * - 大小写不敏感（统一转小写比较），返回词典里的原始写法；
     * - 与 trace 长度差超过 4 的词直接排除，避免短轨迹命中超长词；
     * - 长度差小的优先（等长最前），长度差相同按词典序；
     * - 按小写去重，最多返回 [max] 条；空 trace / 空词典 / `max <= 0` 返回空列表。
     */
    fun candidates(trace: String, dictionary: Set<String>, max: Int = 5): List<String> {
        if (max <= 0) return emptyList()
        val needle = trace.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return dictionary.asSequence()
            .filter { it.isNotBlank() }
            .filter { abs(it.length - needle.length) <= MAX_LENGTH_DELTA }
            .filter { isSubsequence(needle, it.lowercase()) }
            .sortedWith(compareBy({ abs(it.length - needle.length) }, { it.lowercase() }))
            .distinctBy { it.lowercase() }
            .take(max)
            .toList()
    }

    /**
     * 判断这条轨迹是否值得当作滑行输入解码。
     *
     * 点太少（< [minPoints]）或轨迹包围盒的宽、高都小于 [minSpanPx] 时视为点击/抖动，
     * 返回 `false`；任一方向达到跨度阈值才算一次滑行。
     */
    fun shouldDecode(
        points: List<Pair<Float, Float>>,
        minPoints: Int = 4,
        minSpanPx: Float = 24f
    ): Boolean {
        if (points.size < minPoints || points.isEmpty()) return false
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for ((x, y) in points) {
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        val spanX = maxX - minX
        val spanY = maxY - minY
        return spanX >= minSpanPx || spanY >= minSpanPx
    }

    /** [needle] 是否按顺序出现在 [haystack] 中（不要求连续）。两者都应已小写。 */
    private fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.isEmpty()) return true
        if (needle.length > haystack.length) return false
        var matched = 0
        for (c in haystack) {
            if (c == needle[matched]) {
                matched++
                if (matched == needle.length) return true
            }
        }
        return false
    }

    /** 短轨迹命中超长词的防线。 */
    const val MAX_LENGTH_DELTA: Int = 4
}
