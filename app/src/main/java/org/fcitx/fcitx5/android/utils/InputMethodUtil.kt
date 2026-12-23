/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodSubtype
import android.widget.Toast
import androidx.core.text.HtmlCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.FcitxInputMethodService

object InputMethodUtil {

    @JvmField
    val serviceName: String = FcitxInputMethodService::class.java.name

    @JvmField
    val componentName: String =
        ComponentName(appContext, FcitxInputMethodService::class.java).flattenToShortString()

    fun isEnabled(): Boolean {
        return appContext.inputMethodManager.enabledInputMethodList.any {
            it.packageName == BuildConfig.APPLICATION_ID && it.serviceName == serviceName
        }
    }

    fun isSelected(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            appContext.inputMethodManager.currentInputMethodInfo?.let {
                it.packageName == BuildConfig.APPLICATION_ID && it.serviceName == serviceName
            } ?: false
        } else {
            val selected = Settings.Secure.getString(appContext.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            selected != null && ComponentName.unflattenFromString(selected) ==
                ComponentName(appContext, FcitxInputMethodService::class.java)
        }
    }

    fun startSettingsActivity(context: Context) {
        // Some vendor settings apps omit or restrict the direct IME entry.
        fun open(action: String): Boolean = try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (open(Settings.ACTION_INPUT_METHOD_SETTINGS)) return
        val hint = context.getString(R.string.enable_ime_hint, context.getString(R.string.app_name))
        Toast.makeText(context, HtmlCompat.fromHtml(hint, HtmlCompat.FROM_HTML_MODE_LEGACY), Toast.LENGTH_LONG).show()
        open(Settings.ACTION_SETTINGS)
    }

    fun showPicker() {
        try {
            appContext.inputMethodManager.showInputMethodPicker()
        } catch (_: SecurityException) {
            startSettingsActivity(appContext)
        } catch (_: android.view.WindowManager.BadTokenException) {
            startSettingsActivity(appContext)
        }
    }

    fun firstVoiceInput(): Pair<String, InputMethodSubtype>? =
        appContext.inputMethodManager
            .shortcutInputMethodsAndSubtypes
            .firstNotNullOfOrNull {
                it.value.find { subType -> subType.mode.lowercase() == "voice" }
                    ?.let { subType -> it.key.id to subType }
            }

    fun switchInputMethod(
        service: FcitxInputMethodService,
        id: String,
        subtype: InputMethodSubtype
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            service.switchInputMethod(id, subtype)
        } else {
            @Suppress("DEPRECATION")
            appContext.inputMethodManager
                .setInputMethodAndSubtype(service.window.window!!.attributes.token, id, subtype)
        }
    }
}