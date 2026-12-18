/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.UnderlineSpan
import org.fcitx.fcitx5.android.core.FormattedText

/**
 * G28：把 [ComposingStyle] 的计划落到 `CharSequence` 上。
 *
 * 只有这一层碰 `android.text.*`；规则本身在 [ComposingStyle] 里，可单测。
 */
object ComposingSpanApplier {

    /**
     * @param text 引擎给出的组合文本（可能带格式化标记）
     * @param mode 见 [ComposingStyle.Mode]
     * @param highlightColor 既有高亮色
     */
    fun apply(text: FormattedText, mode: ComposingStyle.Mode, highlightColor: Int): CharSequence {
        if (mode == ComposingStyle.Mode.HOST) {
            // 关键：转成纯文本，一个 span 都不带 —— 宿主看到的是"有一段正在组合的字符"，
            // 下划线/颜色由宿主的 EditorInfo 样式决定。
            return text.toString()
        }
        val plain = text.toString()
        val planned = ComposingStyle.spanPlan(mode, plain.length, highlightColor)
        if (planned.isEmpty()) return plain
        return SpannableString(plain).apply {
            planned.forEach { plan ->
                val span = when (plan.kind) {
                    ComposingStyle.SpanPlan.Kind.UNDERLINE -> UnderlineSpan()
                    ComposingStyle.SpanPlan.Kind.BACKGROUND -> BackgroundColorSpan(plan.color)
                }
                setSpan(span, plan.start, plan.end, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
            }
        }
    }
}
