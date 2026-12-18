/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

/**
 * G15「智能粘贴」内核：判断一条剪贴板文本「像什么」，从而在面板条目上给出一个副动作。
 *
 * 纯 Kotlin：不引用 Android 框架、不联网、不启动任何外部 Activity，因此可以直接在 JVM
 * 单元测试里跑。它只负责「像什么 / 标签 / 归一化后的 payload」，是否执行、如何执行由调用方
 * 决定（见 [ClipboardSmartActions] 的接线说明）。
 *
 * 判定策略刻意保守（宁可少给动作，也不猜）：
 * - 只接受 **单行**、trim 后长度 ≤ [MAX_LENGTH] 的文本；多行纯文本一律当普通文本，返回 null。
 * - 优先级固定为 URL > 邮箱 > 电话 > 地址 > null，彼此互斥，不返回多个动作。
 * - URL 必须以 `http(s)://` 或 `www.` 开头；裸域名（`example.com`）、IP、scheme 之外的
 *   字符串都不猜，避免把普通文本变成可点的「打开」。
 * - 邮箱只做「有 `@`、本地部分非空、域名最后一段是字母 TLD」的简单检查，不追求 RFC 完备。
 * - 电话只允许数字与 `+ - 空格 ( )`，并且去掉分隔符后位数在 7–15；短号、超长串、混入字母
 *   的串都不是电话。`+` 只允许出现在开头且最多一个。
 * - 地址只有在「省/市/区/路/街/号」中**至少命中 2 个不同关键词**时才给地图动作；只出现
 *   一个「路」或一个「号」不算地址（「号码」「路过」这类词太容易误判）。
 *
 * G15-接线：面板条目渲染在 [ClipboardEntryUi.setEntry]，由
 * `ClipboardAdapter.onBindViewHolder` 调用 [classify] 后把动作标签画在条目里。
 * 那里点按只把文本提交到当前输入框（与普通点按粘贴同一条路径）+ 记录动作类型日志；
 * 不在这里、也不在接线处启动拨号/浏览器/地图，原因见 `ClipboardEntryUi` 的注释。
 */
internal object ClipboardSmartActions {

    /** 超过这个长度的文本不参与判定：长文多是正文/日志，动作标签没有意义。 */
    const val MAX_LENGTH = 2000

    enum class Action { OPEN_LINK, DIAL, EMAIL, MAP, COPY_ONLY }

    /** [payload] 为归一化后的内容：URL/邮箱/地址为 trim 后的原文，电话为去掉分隔符的号码。 */
    data class Suggestion(val action: Action, val label: String, val payload: String)

    /** 只认识显式 scheme 与 `www.` 前缀，不猜裸域名。 */
    private val LINK = Regex("^(?:https?://|www\\.)\\S+$", RegexOption.IGNORE_CASE)

    /** 简单邮箱：本地部分非空 + 域名最后一个 label 是 ≥2 位字母 TLD。 */
    private val EMAIL =
        Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9\\-]+(?:\\.[A-Za-z0-9\\-]+)*\\.[A-Za-z]{2,}$")

    /** 电话允许的字符集；真正的位数校验在 [normalizePhone] 里做。 */
    private val PHONE_CHARS = Regex("^[0-9+\\-() ]+$")

    private const val LABEL_OPEN = "打开"
    private const val LABEL_EMAIL = "写邮件"
    private const val LABEL_DIAL = "拨号"
    private const val LABEL_MAP = "地图"

    /** 「省/市/区/路/街/号」中至少命中 [ADDRESS_MIN_HITS] 个不同关键词才算地址。 */
    private val ADDRESS_WORDS = listOf("省", "市", "区", "路", "街", "号")
    private const val ADDRESS_MIN_HITS = 2

    /**
     * @return 命中时的动作建议；空白、多行、超长或不像任何一类时返回 null
     * （调用方按普通文本处理，即只有「复制/粘贴」，不要使用 [Action.COPY_ONLY] 以外的兜底）。
     */
    fun classify(text: String): Suggestion? {
        val value = text.trim()
        if (value.isEmpty() || value.length > MAX_LENGTH) return null
        // 多行纯文本不是「一个链接/号码/地址」；trim 之后再检查，允许末尾单个换行。
        if (value.any { it == '\n' || it == '\r' }) return null

        if (LINK.matches(value)) {
            return Suggestion(Action.OPEN_LINK, LABEL_OPEN, value)
        }
        if (EMAIL.matches(value)) {
            return Suggestion(Action.EMAIL, LABEL_EMAIL, value)
        }
        normalizePhone(value)?.let { return Suggestion(Action.DIAL, LABEL_DIAL, it) }
        if (ADDRESS_WORDS.count { value.contains(it) } >= ADDRESS_MIN_HITS) {
            return Suggestion(Action.MAP, LABEL_MAP, value)
        }
        return null
    }

    /**
     * 去掉分隔符后的电话：
     * - 字符集只允许数字与 `+ - ( ) 空格`；
     * - `+` 最多一个且必须在开头（国际区号）；
     * - 位数 7–15（最短固话 7 位，E.164 上限 15 位）。
     */
    private fun normalizePhone(value: String): String? {
        if (!PHONE_CHARS.matches(value)) return null
        if (value.count { it == '+' } > 1) return null
        if (value.contains('+') && !value.startsWith("+")) return null
        val normalized = value
            .replace(" ", "")
            .replace("-", "")
            .replace("(", "")
            .replace(")", "")
        val digits = normalized.count { it.isDigit() }
        if (digits !in 7..15) return null
        return normalized
    }
}
