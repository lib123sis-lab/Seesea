/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.common

import org.fcitx.fcitx5.android.ui.main.SettingsPalette
import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import org.fcitx.fcitx5.android.data.theme.Theme

/**
 * Builds a Material-themed [Context] that follows the active keyboard [Theme].
 *
 * Keeps the Activity/IME context chain and its WindowManager: a configuration-only
 * context has resources but loses the Activity-owned window service.
 */
internal fun materialThemedContext(
    context: Context,
    theme: Theme,
): Context {
    val configuration = Configuration(context.resources.configuration).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (theme.isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    }
    val characterStyle = org.fcitx.fcitx5.android.data.theme.CharacterSettingsTheme.style(theme)
    val style = if (characterStyle != 0) characterStyle else org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
    val wrapped = ContextThemeWrapper(context, style).apply {
        applyOverrideConfiguration(configuration)
    }
    return if (characterStyle != 0) wrapped
    else SettingsPalette
        .resolve(theme, theme.isDark, SettingsPalette.isTablet(wrapped))
        .wrapDialog(wrapped)
}
