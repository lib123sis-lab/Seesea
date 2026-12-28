/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.status

import androidx.annotation.DrawableRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout

sealed class StatusAreaEntry(
    val label: String,
    @DrawableRes
    val icon: Int,
    val active: Boolean
 ) {
    val stableId: String get() = when (this) {
        is Android -> when (type) {
            Android.Type.ThemeList -> "penguin"
            Android.Type.InputMethod -> "inputmethod"
            Android.Type.ReloadConfig -> "reload"
            Android.Type.Link -> "link"
            Android.Type.Keyboard -> "keyboard"
            Android.Type.ToolbarManager -> "manager"
            Android.Type.Clipboard -> "clipboard"
            Android.Type.Translation -> "translation"
            Android.Type.Layout -> "layout"
            Android.Type.Calculator -> "calculator"
            Android.Type.Voice -> "voice"
            Android.Type.Handwriting -> "ink-mode"
            Android.Type.DayNight -> ToolbarLayout.NIGHT_ID
            Android.Type.ImeSettings -> ToolbarLayout.IME_SETTINGS_ID
            Android.Type.CompactKeyboard -> ToolbarLayout.COMPACT_ID
        }
        is Fcitx -> org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout.actionId(action.icon, action.name)
    }
    class Android(label: String, icon: Int, val type: Type, active: Boolean = false) :
        StatusAreaEntry(label, icon, active) {
        enum class Type {
            InputMethod,
            ReloadConfig,
            Link,
            Keyboard,
            ThemeList,
            ToolbarManager,
            Clipboard,
            Handwriting,
            Translation,
            Layout,
            Calculator,
            DayNight,
            ImeSettings,
            CompactKeyboard,
            Voice
        }
    }

    class Fcitx(val action: Action, label: String, icon: Int, active: Boolean) :
        StatusAreaEntry(label, icon, active)

    companion object {
        private fun drawableFromIconName(icon: String) = when (icon) {
            // androidkeyboard
            "tools-check-spelling" -> R.drawable.ic_baseline_spellcheck_24
            // fcitx5-chinese-addons
            "fcitx-chttrans-active" -> R.drawable.ic_fcitx_status_chttrans_trad
            "fcitx-chttrans-inactive" -> R.drawable.ic_fcitx_status_chttrans_simp
            "fcitx-punc-active" -> R.drawable.ic_fcitx_status_punc_active
            "fcitx-punc-inactive" -> R.drawable.ic_fcitx_status_punc_inactive
            "fcitx-fullwidth-active" -> R.drawable.ic_fcitx_status_fullwidth_active
            "fcitx-fullwidth-inactive" -> R.drawable.ic_fcitx_status_fullwidth_inactive
            "fcitx-remind-active" -> R.drawable.ic_fcitx_status_prediction_active
            "fcitx-remind-inactive" -> R.drawable.ic_fcitx_status_prediction_inactive
            // fcitx5-unikey
            "document-edit" -> R.drawable.ic_baseline_edit_24
            "character-set" -> R.drawable.ic_baseline_text_format_24
            "edit-find" -> R.drawable.ic_baseline_search_24
            // fallback
            "" -> 0
            else -> {
                if (icon.endsWith("-inactive")) {
                    R.drawable.ic_baseline_code_off_24
                } else {
                    R.drawable.ic_baseline_code_24
                }
            }
        }

        fun fromAction(it: Action): Fcitx {
            val active = it.icon.endsWith("-active") || it.isChecked
            return Fcitx(it, it.shortText, drawableFromIconName(it.icon), active)
        }
    }
}
