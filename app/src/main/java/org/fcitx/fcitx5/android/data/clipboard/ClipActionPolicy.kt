/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

/**
 * 剪贴板条目的「内容动作」判定。
 *
 * 纯函数：只看文本本身，不碰 Android 框架、不联网、不调用任何系统服务。
 *
 * 这里有一条刻意保留的边界——**不猜**：
 * - 只有形态能一眼确认时才给动作。擦边的一律返回空列表，交还给用户自己复制粘贴：
 *   - 带空格或分隔符的号码（`138 0013 8000`、`138-0013-8000`）不是「纯数字」，不给 CALL；
 *   - 含 `@` 但不是合法邮箱的片段（`abc@def`）不给 OPEN，也不给 CALL；
 *   - 没有 scheme 又没有域名后缀的裸字符串（`example`、`3.14`）不当链接。
 * - 邮箱优先于号码：即使本地部分全是数字（`123@example.com`）也不会被当成电话。
 * - 四类互斥且有序：邮箱 > 纯数字号码 > 链接 > 地址，不会同时返回多个动作。
 *
 * 返回的动作只描述「像什么」，点击后的副作用由调用方用显式 Intent 完成；
 * 尤其 CALL 只允许 `ACTION_DIAL`（填好号码让用户自己按拨出），绝不直接外呼。
 */
object ClipActionPolicy {

    enum class ClipAction { COPY, OPEN, CALL, MAP }

    /** 7–15 位纯数字：大陆手机号 11 位，最短的固话 7 位，最长按 E.164 取 15 位。 */
    private val PURE_DIGITS = Regex("^\\d{7,15}$")

    private val EMAIL = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9\\-]+(\\.[A-Za-z0-9\\-]+)+\\.[A-Za-z]{2,}$")

    private val SCHEME_URL = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

    /** `xxx.com` 形态：至少一个点，顶级域为 2 位以上字母，可带路径。 */
    private val BARE_DOMAIN =
        Regex("^[A-Za-z0-9][A-Za-z0-9\\-]*(\\.[A-Za-z0-9][A-Za-z0-9\\-]*)*\\.[A-Za-z]{2,}(/\\S*)?$")

    /** 地址线索词；命中任意一个且整条够长（≥6）才认作地址。 */
    private val MAP_WORDS = listOf("地图", "地址", "路", "街", "号")

    fun actionsFor(text: String): List<ClipAction> {
        val value = text.trim()
        if (value.isEmpty()) return emptyList()
        // 邮箱：明确不猜，既不当号码也不当链接。
        if (EMAIL.matches(value)) return emptyList()
        if (PURE_DIGITS.matches(value)) return listOf(ClipAction.CALL)
        if (webUri(value) != null) return listOf(ClipAction.OPEN)
        if (value.length >= 6 && MAP_WORDS.any { value.contains(it) }) return listOf(ClipAction.MAP)
        return emptyList()
    }

    fun webUri(text: String): String? {
        val value = text.trim()
        return when {
            SCHEME_URL.matches(value) -> value.replaceRange(0, value.indexOf(':'), value.substringBefore(':').lowercase())
            BARE_DOMAIN.matches(value) -> "https://$value"
            else -> null
        }
    }

    /**
     * 只有 7–15 位纯数字才生成 `tel:` URI；其余返回 null，由调用方放弃这次拨号。
     * 用 `tel:` 而不是 `telprompt:`，配合 `ACTION_DIAL` 只预填号码。
     */
    fun telUri(text: String): String? {
        val value = text.trim()
        if (!PURE_DIGITS.matches(value)) return null
        return "tel:$value"
    }
}
