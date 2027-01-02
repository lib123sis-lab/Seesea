// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PenguinAppearance
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.utils.AppUtil

/** Shared by the tools panel, the main toolbar, the candidate tools and key shortcuts. */
internal object ToolbarActions {
    fun openImeSettings(service: FcitxInputMethodService) {
        try {
            AppUtil.launchSettingsHome(service)
            service.requestResumeAfterExternalActivity()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(service, R.string.toolbar_ime_settings_failed, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(service, R.string.toolbar_ime_settings_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleAppearance() = ThemeManager.cycleAppearance()

    fun appearanceDescription(context: Context): String {
        val options = context.resources.getStringArray(R.array.i18n_misc_appearance_options)
        val current = ThemeManager.appearanceMode
        return context.getString(R.string.toolbar_day_night) + " · " + context.getString(
            R.string.i18n_misc_night_cycle, options[current.ordinal], options[current.next().ordinal]
        )
    }

    fun chooseAppearance(context: Context, service: FcitxInputMethodService, refresh: () -> Unit) {
        val session = service.inputSessionId
        service.showDialog(materialDialogBuilder(context)
            .setTitle(R.string.toolbar_day_night)
            .setSingleChoiceItems(R.array.i18n_misc_appearance_options, ThemeManager.appearanceMode.ordinal) { dialog, index ->
                if (session == service.inputSessionId) {
                    ThemeManager.setAppearance(PenguinAppearance.entries[index])
                    // Auto can resolve to the same palette and skip runtime palette invalidation.
                    refresh()
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create())
    }
}
