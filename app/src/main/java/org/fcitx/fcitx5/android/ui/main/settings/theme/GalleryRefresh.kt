// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

internal object GalleryRefresh {
    // When every moving card is clipped the next draw or scroll restarts the clock.
    // Visible cards still need occasional checks for a change in power policy.
    fun delay(visible: Boolean, allowed: Boolean): Long? = when {
        !visible -> null
        allowed -> 100L
        else -> 1500L
    }
}
