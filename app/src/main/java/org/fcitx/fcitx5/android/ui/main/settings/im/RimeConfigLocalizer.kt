/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.content.Context
import org.fcitx.fcitx5.android.R

/**
 * The Rime addon ships its config metadata with English descriptions and enum labels because
 * native gettext is not wired to the app locale. Translate the keys we know about and leave
 * anything else untouched for forward compatibility.
 *
 * Shared by the grouped-card input method config page; entries are keyed by the fcitx config
 * key so the mapping survives label changes in the addon.
 */
internal object RimeConfigLocalizer {

    fun title(context: Context, key: String): String? = when (key) {
        "PreeditMode" -> R.string.i18n_rime_config_preedit_mode
        "InputState" -> R.string.i18n_rime_config_shared_state
        "SwitchInputMethodBehavior" -> R.string.i18n_rime_config_switch_action
        "PreeditCursorPositionAtBeginning" -> R.string.i18n_rime_config_cursor_beginning
        "UserDataDir" -> R.string.i18n_rime_config_user_data_dir
        "Deploy" -> R.string.i18n_rime_config_deploy
        "Synchronize" -> R.string.i18n_rime_config_synchronize
        "LatinModeNameFromSchema" -> R.string.i18n_rime_config_latin_mode_name
        else -> null
    }?.let(context::getString)

    fun summary(context: Context, key: String, fallback: String?): String? =
        if (key == "PreeditCursorPositionAtBeginning") {
            context.getString(R.string.i18n_rime_config_cursor_beginning_summary)
        } else {
            fallback
        }

    fun entries(context: Context, key: String, entries: List<String>): List<String> {
        val labels: Map<String, Int> = when (key) {
            "PreeditMode" -> mapOf(
                "Do not show" to R.string.i18n_rime_config_preedit_mode_hidden,
                "不显示" to R.string.i18n_rime_config_preedit_mode_hidden,
                "不顯示" to R.string.i18n_rime_config_preedit_mode_hidden,
                "Composing text" to R.string.i18n_rime_config_preedit_mode_composing,
                "编辑中文本" to R.string.i18n_rime_config_preedit_mode_composing,
                "編輯中文字" to R.string.i18n_rime_config_preedit_mode_composing,
                "Commit preview" to R.string.i18n_rime_config_preedit_mode_commit,
                "提交预览" to R.string.i18n_rime_config_preedit_mode_commit,
                "提交預覽" to R.string.i18n_rime_config_preedit_mode_commit
            )
            "InputState" -> mapOf(
                "Follow Global Configuration" to R.string.i18n_rime_config_shared_state_follow,
                "跟随全局选项" to R.string.i18n_rime_config_shared_state_follow,
                "跟隨全域選項" to R.string.i18n_rime_config_shared_state_follow,
                "All" to R.string.i18n_rime_config_shared_state_all,
                "全部" to R.string.i18n_rime_config_shared_state_all,
                "Program" to R.string.i18n_rime_config_shared_state_program,
                "程序" to R.string.i18n_rime_config_shared_state_program,
                "程式" to R.string.i18n_rime_config_shared_state_program,
                "No" to R.string.i18n_rime_config_shared_state_no,
                "否" to R.string.i18n_rime_config_shared_state_no
            )
            "SwitchInputMethodBehavior" -> mapOf(
                "Clear" to R.string.i18n_rime_config_switch_clear,
                "清空" to R.string.i18n_rime_config_switch_clear,
                "Commit raw input" to R.string.i18n_rime_config_switch_raw,
                "提交原始输入" to R.string.i18n_rime_config_switch_raw,
                "提交原始輸入" to R.string.i18n_rime_config_switch_raw,
                "Commit composing text" to R.string.i18n_rime_config_switch_composing,
                "提交编辑中文本" to R.string.i18n_rime_config_switch_composing,
                "提交編輯中文字" to R.string.i18n_rime_config_switch_composing,
                "Commit commit preview" to R.string.i18n_rime_config_switch_commit,
                "提交预览" to R.string.i18n_rime_config_switch_commit,
                "提交預覽" to R.string.i18n_rime_config_switch_commit
            )
            else -> emptyMap()
        }
        if (labels.isEmpty()) return entries
        return entries.map { entry -> labels[entry]?.let(context::getString) ?: entry }
    }
}
