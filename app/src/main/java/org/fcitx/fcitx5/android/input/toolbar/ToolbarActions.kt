// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PenguinAppearance
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder

/** Shared by the tools panel, the main toolbar, the candidate tools and key shortcuts. */
internal object ToolbarActions {
    fun systemSettingsIntent(): Intent =
        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openSystemSettings(service: FcitxInputMethodService) {
        try {
            service.startActivity(systemSettingsIntent())
            service.requestResumeAfterExternalActivity()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(service, R.string.toolbar_system_settings_failed, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(service, R.string.toolbar_system_settings_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // Auto can already be light or dark. A tap should always change the visible palette.
    private val nextAppearance: PenguinAppearance
        get() = if (ThemeManager.activeTheme.isDark) PenguinAppearance.Light else PenguinAppearance.Dark

    fun toggleAppearance() = ThemeManager.setAppearance(nextAppearance)

    fun appearanceDescription(context: Context): String {
        val options = context.resources.getStringArray(R.array.i18n_misc_appearance_options)
        return context.getString(R.string.toolbar_day_night) + " · " + context.getString(
            R.string.i18n_misc_night_cycle, options[ThemeManager.appearanceMode.ordinal], options[nextAppearance.ordinal]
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
