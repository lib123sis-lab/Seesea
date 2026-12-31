/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import android.content.SharedPreferences
import org.fcitx.fcitx5.android.R

/**
 * D-04（键盘内「长按地球键」面板）与语言页共享的状态契约。
 *
 * 权威定义在 `data/keyboard/KeyboardModeState.kt` 的 `KeyboardModeStore` companion
 * （`PREFS = "language-page-keyboards"`、`order` / `enabled` / `current`）。这里保留同值常量，
 * 让 input 层只读这一份 prefs；写回统一走 `InputModeController` → `KeyboardModeStore.select`：
 * 面板不增删键盘，所以语言页删掉的键盘不会再从长按面板里冒出来，两边看到的是同一组
 * 键盘、同一个当前项。
 *
 * 只列 Seesea 自己已启用的键盘（[SeeseaKeyboard]），绝不列系统里其它输入法。
 */
internal enum class SeeseaKeyboard(val id: String, val labelRes: Int) {
    PINYIN_26("pinyin_26", R.string.settings_language_mode_pinyin_26),
    PINYIN_9("pinyin_9", R.string.settings_language_mode_pinyin_9),
    HANDWRITING("handwriting", R.string.i18n_m2_mode_handwriting),
    ENGLISH("english", R.string.i18n_m2_mode_english),
    WUBI("wubi", R.string.layout_wubi),
    STROKE("stroke", R.string.layout_stroke),
    JAPANESE("ja", R.string.layout_ja),
    KOREAN("ko", R.string.layout_ko),
    FRENCH("fr", R.string.layout_fr),
    GERMAN("de", R.string.layout_de),
    RUSSIAN("ru", R.string.layout_ru),
    XIAOHE("sp_xiaohe", R.string.sp_xiaohe),
    ZIRANMA("sp_ziranma", R.string.sp_ziranma),
    MICROSOFT("sp_ms", R.string.sp_ms);

    companion object {
        fun ofId(id: String?): SeeseaKeyboard? =
            id?.let { value -> entries.firstOrNull { it.id == value } }
    }
}

internal object KeyboardPickerPanel {
    /** 与 `KeyboardModeStore.PREFS` 同一份 prefs（input 层只读）。 */
    const val PREFS = "language-page-keyboards"
    /** 与 `KeyboardModeStore.KEY_ORDER` 同一个 key（逗号分隔的 [SeeseaKeyboard.id]）。 */
    const val KEY_ORDER = "order"
    /** 与 `KeyboardModeStore.KEY_ENABLED` 同一个 key（语言页当前展示的键盘，有序子集）。 */
    const val KEY_ENABLED = "enabled"
    /** 与 `KeyboardModeStore.KEY_CURRENT` 同一个 key（当前键盘的 [SeeseaKeyboard.id]）。 */
    const val KEY_CURRENT = "current"

    /** 语言页从没打开过时的默认顺序，与 D-04 要求的顺序一致。 */
    val CANONICAL: List<SeeseaKeyboard> = listOf(
        SeeseaKeyboard.PINYIN_26,
        SeeseaKeyboard.PINYIN_9,
        SeeseaKeyboard.HANDWRITING,
        SeeseaKeyboard.ENGLISH,
    )

    /**
     * 面板条目：先按语言页 `order` 里的顺序，再补上 `order` 里缺的（这样即便偏好是旧的、
     * 只有两项，也不会把 26/9/手写/英语里的其它项吞掉），最后只保留语言页 `enabled`
     * 当前展示的键盘。`enabled` 缺失或为空时列出默认四项，避免旧偏好把面板清空。
     */
    fun ordered(prefs: SharedPreferences): List<SeeseaKeyboard> {
        val stored = parseIds(prefs.getString(KEY_ORDER, null))
        val order = stored + SeeseaKeyboard.entries.filter { it !in stored }
        val enabledRaw = prefs.getString(KEY_ENABLED, null) ?: return order.filter { it in CANONICAL }
        val enabled = parseIds(enabledRaw).toSet()
        if (enabled.isEmpty()) return order.filter { it in CANONICAL }
        val filtered = order.filter { it in enabled }
        return filtered + CANONICAL.filter { it in enabled && it !in filtered }
    }

    private fun parseIds(raw: String?): List<SeeseaKeyboard> = raw
        .orEmpty()
        .split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .mapNotNull(SeeseaKeyboard::ofId)
        .distinct()

    fun current(prefs: SharedPreferences): SeeseaKeyboard? =
        SeeseaKeyboard.ofId(prefs.getString(KEY_CURRENT, null))
}
