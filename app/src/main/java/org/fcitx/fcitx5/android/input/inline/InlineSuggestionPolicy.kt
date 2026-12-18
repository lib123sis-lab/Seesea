// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.input.inline

/**
 * G9 内联建议的纯策略层。
 *
 * 本分支的内联建议只有一个内容来源：剪贴板最近一条文本。系统 API
 * （`InlineSuggestion` / `InlineSuggestionsResponse`）只允许自动填充服务构造内容，
 * 输入法本身只能给出 `InlineSuggestionsRequest` 规格，因此“剪贴板文本 → 建议”的
 * 展示由输入法自己的候选条完成，这里只负责判断与整形，不依赖任何 Android API，
 * 便于在 JVM 单元测试里穷举边界。
 */
object InlineSuggestionPolicy {

    /** 单次最多提供的候选数量。 */
    const val MAX_SUGGESTIONS = 3

    /** 允许作为建议的内容上限（字符数）。超过上限的文本整条不提供。 */
    const val MAX_CHARS = 80

    /** UI 短标签上限（字符数，含省略号）。 */
    const val MAX_LABEL_CHARS = 12

    private const val ELLIPSIS = "\u2026"

    /**
     * 是否允许把 [text] 作为一条内联建议提供。
     *
     * 空指针、空白、超长、密码框、编辑器没有焦点时一律返回 false。
     */
    fun shouldOffer(text: String?, hasFocusEditor: Boolean, isPassword: Boolean): Boolean {
        if (!hasFocusEditor || isPassword) return false
        val raw = text ?: return false
        val normalized = normalize(raw, MAX_CHARS + 1)
        if (normalized.isEmpty()) return false
        return normalized.length <= MAX_CHARS
    }

    /**
     * 给建议内容的可读摘要：trim、折叠连续空白，超过 [MAX_CHARS] 时保留首尾并插入省略号。
     */
    fun snippet(text: String): String {
        val normalized = normalize(text)
        if (normalized.length <= MAX_CHARS) return normalized
        val head = MAX_CHARS / 2
        val tail = MAX_CHARS - head - ELLIPSIS.length
        return normalized.take(head) + ELLIPSIS + normalized.takeLast(tail)
    }

    /**
     * 给 UI 的短标签：不超过 [MAX_LABEL_CHARS] 个字符，截断时以省略号结尾。
     */
    fun label(text: String): String {
        val normalized = normalize(text, MAX_LABEL_CHARS + 1)
        if (normalized.length <= MAX_LABEL_CHARS) return normalized
        val end = MAX_LABEL_CHARS - ELLIPSIS.length
        return normalized.take(if (normalized[end - 1].isHighSurrogate()) end - 1 else end) + ELLIPSIS
    }

    /** trim + 把任意一段连续空白（空格/换行/制表符/全角空格）折叠成一个半角空格。 */
    private fun normalize(text: String, limit: Int = Int.MAX_VALUE): String {
        val out = StringBuilder(minOf(text.length, limit))
        var pendingSpace = false
        for (ch in text) {
            if (ch.isWhitespace()) {
                pendingSpace = out.isNotEmpty()
            } else {
                if (pendingSpace) {
                    out.append(' ')
                    pendingSpace = false
                }
                out.append(ch)
                if (out.length >= limit) break
            }
        }
        return out.toString()
    }
}
