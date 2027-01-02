// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keyboard

/** Zero uses the automatic width. Only an explicit drag stores a width in dp. */
internal object NineKeyColumnPrefs {
    const val PREFS = "nine-key-side-column"
    const val KEY_WIDTH_DP = "width_dp"
    const val MIN_WIDTH_DP = 48
    const val MAX_WIDTH_DP = 56
}
