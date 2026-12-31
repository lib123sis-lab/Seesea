// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

/** Only applied to the compact dictation context. Keep capacity for the editor and IME. */
internal object HyWorkers {
    fun count(processors: Int, constrained: Boolean) = when {
        constrained -> 3
        processors >= 8 -> 5
        processors >= 6 -> 4
        else -> 3
    }
}
