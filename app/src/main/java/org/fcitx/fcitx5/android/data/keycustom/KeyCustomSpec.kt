/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.keycustom

import android.content.Context
import org.fcitx.fcitx5.android.R

/**
 * 单个按键的自定义：长按弹出哪些符号、连按两下做什么。
 *
 * [key] 是键面上显示的字符（字母不区分大小写匹配），[popup] 非空时替换该键原来的长按面板，
 * [doubleTapText] 与 [doubleTapAction] 二选一（文字优先），都为空表示只管长按。
 */
data class KeyCustomSpec(
    val key: String,
    val popup: List<String> = emptyList(),
    val doubleTapText: String? = null,
    val doubleTapAction: String? = null,
    val layout: KeyLayout = KeyLayout.SHARED
) {
    fun matches(other: KeyCustomSpec) = layout == other.layout && key.trim().equals(other.key.trim(), true)
    val isEmpty: Boolean
        get() = popup.isEmpty() && doubleTapText.isNullOrBlank() && doubleTapAction.isNullOrBlank()
}

enum class KeyLayout(val modeId: String? = null) {
    SHARED, PINYIN("pinyin_26"), NINE("pinyin_9"), ENGLISH("english"),
    WUBI("wubi"), STROKE("stroke"), XIAOHE("sp_xiaohe"), ZIRANMA("sp_ziranma"),
    MICROSOFT("sp_ms"), JAPANESE("ja"), KOREAN("ko"), FRENCH("fr"), GERMAN("de"), RUSSIAN("ru");

    companion object {
        fun enabled(ids: List<String>) = ids.mapNotNull(::forMode).distinct()
        fun forMode(id: String?) = entries.firstOrNull { it.modeId != null && it.modeId == id }
    }
}

object KeyCustomSpecs {

    /** 长按面板里最多放几个符号。 */
    const val MAX_POPUP = 6

    /** 双击输入的文字最长多少字符。 */
    const val MAX_TEXT = 60

    /** 最多能自定义多少个键。 */
    const val MAX_ENTRIES = 192 // 96 legacy rules can expand to two independent layouts each.

    /** Three-column records exist in older backups only. Explicit scopes take precedence. */
    internal fun splitLegacy(specs: List<KeyCustomSpec>): List<KeyCustomSpec> {
        if (specs.none { it.layout == KeyLayout.SHARED }) return specs
        val result = specs.filterNot { it.layout == KeyLayout.SHARED }.toMutableList()
        for (spec in specs) if (spec.layout == KeyLayout.SHARED) {
            for (layout in listOf(KeyLayout.PINYIN, KeyLayout.ENGLISH)) {
                val scoped = spec.copy(layout = layout)
                if (result.none { it.matches(scoped) }) result += scoped
            }
        }
        return result
    }

    /** 双击可打开的功能入口：id 与菜单文案。 */
    val ACTIONS: List<Pair<String, Int>> = listOf(
        "clipboard" to R.string.key_custom_action_clipboard,
        "calculator" to R.string.key_custom_action_calculator,
        "voice" to R.string.key_custom_action_voice,
        "status" to R.string.key_custom_action_status,
        "symbols" to R.string.key_custom_action_symbols,
        "translation" to R.string.hy_translate,
        "link" to R.string.i18n_m2_toolbar_link,
        "layout" to R.string.i18n_m2_toolbar_layout,
        "picker" to R.string.i18n_m2_mode_picker_title,
        "handwriting" to R.string.i18n_misc_entry_handwriting,
        "ink-mode" to R.string.custom_ink_surface,
        "typing" to R.string.ink_mode_typing,
        "theme" to R.string.i18n_m2_toolbar_theme,
        "pair" to R.string.custom_layout_pair
    )

    enum class Problem { EMPTY_KEY, KEY_TOO_LONG, TOO_MANY_POPUP, POPUP_TOO_LONG, TEXT_TOO_LONG }

    /**
     * 存储格式：一行一个键，`键<TAB>长按符号(逗号分隔)<TAB>双击定义`，
     * 双击定义是 `t:文字` 或 `a:功能id`，可以为空。
     */
    fun parseTable(text: String): List<KeyCustomSpec> {
        val out = ArrayList<KeyCustomSpec>()
        for (raw in text.split('\n')) {
            val line = raw.trimEnd('\r')
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val parts = line.split('\t')
            if (parts.size < 3) continue
            val key = parts[0].trim()
            if (key.isEmpty()) continue
            val popup = parts[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val dt = parts[2].trim()
            val dtText = dt.removePrefix("t:").takeIf { dt.startsWith("t:") && it.isNotEmpty() }
            val dtAction = dt.removePrefix("a:").takeIf { dt.startsWith("a:") && it.isNotEmpty() }
            val layout = if (parts.size < 4) KeyLayout.SHARED else
                KeyLayout.values().firstOrNull { it.name == parts[3] } ?: continue
            val spec = KeyCustomSpec(key, popup, dtText, dtAction, layout)
            if (!spec.isEmpty) out += spec
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }

    fun format(specs: List<KeyCustomSpec>): String =
        specs.take(MAX_ENTRIES).filterNot { it.isEmpty }.joinToString("\n") { spec ->
            val popup = spec.popup.joinToString(",")
            val dt = when {
                !spec.doubleTapText.isNullOrBlank() -> "t:" + spec.doubleTapText.trim()
                !spec.doubleTapAction.isNullOrBlank() -> "a:" + spec.doubleTapAction.trim()
                else -> ""
            }
            spec.key.trim() + "\t" + popup + "\t" + dt +
                if (spec.layout == KeyLayout.SHARED) "" else "\t" + spec.layout.name
        }

    fun validate(spec: KeyCustomSpec): Problem? {
        val key = spec.key.trim()
        if (key.isEmpty()) return Problem.EMPTY_KEY
        if (key.length > 2) return Problem.KEY_TOO_LONG
        if (spec.popup.size > MAX_POPUP) return Problem.TOO_MANY_POPUP
        if (spec.popup.any { it.length > 4 }) return Problem.POPUP_TOO_LONG
        if ((spec.doubleTapText?.trim()?.length ?: 0) > MAX_TEXT) return Problem.TEXT_TOO_LONG
        return null
    }

    fun actionTitle(context: Context, id: String): String? =
        ACTIONS.firstOrNull { it.first == id }?.let { context.getString(it.second) }

    /** 一条自定义的人话摘要，列表行与确认框共用。 */
    fun describe(context: Context, spec: KeyCustomSpec): String {
        val parts = ArrayList<String>()
        if (spec.popup.isNotEmpty()) {
            parts += context.getString(R.string.key_custom_desc_popup, spec.popup.joinToString(" "))
        }
        if (!spec.doubleTapText.isNullOrBlank()) {
            parts += context.getString(R.string.key_custom_desc_double_text, spec.doubleTapText.trim())
        } else if (!spec.doubleTapAction.isNullOrBlank()) {
            val title = actionTitle(context, spec.doubleTapAction)
            if (title != null) parts += context.getString(R.string.key_custom_desc_double_action, title)
        }
        return if (parts.isEmpty()) context.getString(R.string.key_custom_desc_empty) else parts.joinToString(" · ")
    }
}
