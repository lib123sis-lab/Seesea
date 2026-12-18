// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.fcitx.fcitx5.android.R

internal object CharacterSettingsTheme {
    /** Zero keeps the original Material/Dynamic Color scheme. */
    fun style(theme: Theme, dark: Boolean = theme.isDark): Int = when {
        PenguinTheme.isPenguin(theme) -> if (dark) R.style.Theme_FcitxPenguinDark else R.style.Theme_FcitxPenguinLight
        else -> 0
    }
}
