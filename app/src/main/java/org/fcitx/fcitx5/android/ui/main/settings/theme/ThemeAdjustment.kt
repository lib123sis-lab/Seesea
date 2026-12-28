// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

/** The same controls and order for a personal photo and a built-in preset. */
internal enum class ThemeAdjustment {
    GLASS, CORNERS, OPACITY, BRIGHTNESS;

    companion object {
        fun available(showKeys: Boolean, sdk: Int) = buildList {
            if (sdk >= 31) add(GLASS)
            if (showKeys) {
                add(CORNERS)
                add(OPACITY)
            }
            add(BRIGHTNESS)
        }
    }
}
