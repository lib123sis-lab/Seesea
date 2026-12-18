// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

internal object SettingsGlyphs {
    fun useSystem(text: CharSequence?): Boolean = text != null && text.length in 1..4 &&
        text.all { it in "‹›⌄⌃〈〉←→↑↓↕⋮⋯×✓✔✕✗−＋+" || it in '\uE000'..'\uF8FF' }
}
