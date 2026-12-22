// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

internal object ThemeGridSize {
    fun columns(widthDp: Int): Int = (widthDp / 150).coerceIn(3, 8)
}
