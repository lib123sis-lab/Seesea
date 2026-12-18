// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

/** Historical backup fields; these do not control the current toolbar layout. */
internal object LegacyToolbarVisibilitySchema {
    const val STORE = "toolbar-visibility-v1"
    val KEYS = setOf("Penguin", "Clipboard", "Calculator", "Voice")
}
