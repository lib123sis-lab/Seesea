// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

/** Limit layout work only. Sensitivity affects retention and sharing, never the displayed characters. */
internal object ClipboardPreview {
    fun card(text: String): String = text.lineSequence().take(4).joinToString("\n") { it.take(128) }
    fun menu(text: String): String = text.take(1024).replace('\n', ' ')
}
