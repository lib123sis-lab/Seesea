// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

/** The same controls and order for a personal photo and a built-in preset. */
internal enum class ThemeAdjustment {
    TONE, BLUR, OPACITY, CORNERS;

    companion object {
        fun available(showKeys: Boolean, sdk: Int) = buildList {
            add(TONE)
            if (showKeys) {
                if (sdk >= 31) add(BLUR)
                add(OPACITY)
                add(CORNERS)
            }
        }
    }
}
