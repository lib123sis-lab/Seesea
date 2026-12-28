// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard.Mode

/** Auto-floating and the user's temporary override belong to a single editor. */
internal class CompactKeyboardSession {
    var mode = Mode.FULL
        private set
    var host: String? = null
        private set
    private var active = false
    private var automatic = false
    private var overrideMode: Mode? = null

    fun start(packageName: String?, restarting: Boolean, selected: Mode, autoFloat: Boolean) {
        if (!restarting || !active || host != packageName || automatic != autoFloat) overrideMode = null
        active = true
        host = packageName
        automatic = autoFloat
        resolve(selected)
    }

    fun preferencesChanged(selected: Mode, membershipChanged: Boolean, autoFloat: Boolean) {
        automatic = active && autoFloat
        // A selection must also work when it equals the preference hidden by auto-floating.
        overrideMode = if (active && !membershipChanged && automatic) selected else null
        resolve(selected)
    }

    /** Tools inside an automatic window must not replace the preferred layout for other apps. */
    fun selectForEditor(selected: Mode): Boolean {
        if (!automatic) return false
        overrideMode = selected
        mode = selected
        return true
    }

    fun finish(selected: Mode) {
        active = false
        host = null
        automatic = false
        overrideMode = null
        mode = selected
    }

    private fun resolve(selected: Mode) {
        mode = if (automatic) overrideMode ?: Mode.FLOATING else selected
    }
}
