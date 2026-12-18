/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.dialog

import android.content.Context
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.InputMethodScope
import org.fcitx.fcitx5.android.utils.inputMethodManager
import org.fcitx.fcitx5.android.utils.localizedDisplayName

data class InputMethodData(
    val uniqueName: String,
    val name: String,
    val ime: Boolean
) {
    companion object {
        suspend fun resolve(fcitx: FcitxAPI, context: Context): List<InputMethodData> {
            val available = fcitx.availableIme().associateBy { it.uniqueName }
            val enabledNames = InputMethodScope.enabled(
                fcitx.enabledIme().map { it.uniqueName }, available.keys
            )
            val enabled = enabledNames.mapNotNull { name -> available[name]?.let {
                InputMethodData(it.uniqueName, it.localizedDisplayName(context), false)
            } }.toMutableList()
            enabled += context.inputMethodManager.enabledInputMethodList
                .filter { it.packageName != context.packageName }
                .map {
                    val label = it.loadLabel(context.packageManager).toString()
                    InputMethodData(it.id, label, true)
                }
            return enabled.toList()
        }
    }
}
