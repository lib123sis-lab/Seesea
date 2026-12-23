// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

internal object LegacyNavigation {
    fun bottom(visible: Int, stable: Int, frame: Int): Int {
        if (visible <= 0 || stable <= 0 || frame <= 0 || visible > maxOf(stable, frame)) return 0
        return minOf(visible, stable, frame)
    }
}
