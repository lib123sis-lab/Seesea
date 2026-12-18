/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

/**
 * G28：组合文本（composing text）到底交给谁画。
 *
 * 背景：`updateComposingText()` 一直用 `FormattedText.toSpannedString(highlightColor)` 把我们自己的
 * 背景色 / 粗体 / 删除线写进 `InputConnection`。这在绝大多数宿主里是"锦上添花"，但有两类宿主会顶掉它：
 * 一是自己给候选段画下划线的（不少国产 IM 宿主与 WebView），二是把 span 当成富文本提交的
 * （于是候选没上屏，先被当成带颜色的正文）。
 *
 * 这里的做法是不猜宿主行为，而是给用户一个开关：
 * - [Mode.FULL]（默认）：保持原样，颜色 / 粗体 / 下划线都由我们给。
 * - [Mode.HOST]：只把"这是正在拼写"这件事交给宿主 —— 我们一个 span 都不加，宿主自己画下划线。
 *
 * 纯 Kotlin，可单测；真正构造 `Spannable` 的代码在 [ComposingSpanApplier]。
 */
object ComposingStyle {

    enum class Mode {
        /** 我们自己上色（既有行为）。 */
        FULL,

        /** 只依赖宿主的组合态样式，不加任何 span。 */
        HOST,
    }

    /** 纯数据，避免 JVM 单测里碰 android.text.*（stub 里会抛）。 */
    data class SpanPlan(
        val kind: Kind,
        val start: Int,
        val end: Int,
        val color: Int,
    ) {
        enum class Kind { UNDERLINE, BACKGROUND }
    }

    fun mode(hostStyle: Boolean): Mode = if (hostStyle) Mode.HOST else Mode.FULL

    /**
     * @param length 组合文本长度（按 UTF-16）
     * @param highlightColor 既有高亮背景色
     * @return 需要施加的 span 计划；[Mode.HOST] 恒为空
     */
    fun spanPlan(mode: Mode, length: Int, highlightColor: Int): List<SpanPlan> {
        if (mode == Mode.HOST) return emptyList()
        if (length <= 0) return emptyList()
        return listOf(
            SpanPlan(SpanPlan.Kind.UNDERLINE, 0, length, highlightColor),
            SpanPlan(SpanPlan.Kind.BACKGROUND, 0, length, highlightColor),
        )
    }
}
