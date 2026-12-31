// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.pm.ActivityInfo

/** Changes handled by InputView and its child keys. Keep in sync with input_method.xml. */
internal object InputWindowConfiguration {
    private const val handled = ActivityInfo.CONFIG_UI_MODE or ActivityInfo.CONFIG_ORIENTATION or
        ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
        ActivityInfo.CONFIG_SCREEN_LAYOUT

    // Configuration.diff also includes the window bounds/rotation bit. Android's
    // diffPublicOnly omits it, but that API is not part of the public SDK.
    private const val windowBounds = 0x20000000

    fun handledInPlace(changes: Int) = changes and (handled or windowBounds).inv() == 0
}

/**
 * A rotation can prompt Android to restart an existing editor with a new
 * InputConnection. Keep its live composition only for a framework-confirmed
 * restart of that field. No text, keys or previous connection are saved.
 */
internal class RotationRestart {
    class Editor(
        val binding: Any, val keyboard: Any, val session: Long, val host: String,
        val id: Int, val type: Int, val options: Int, val cursor: Int,
        val key: Long, val movement: Long
    )

    private var pending: Editor? = null
    private var since = 0L

    fun begin(editor: Editor?, now: Long) {
        pending = editor?.takeIf { it.id > 0 && it.cursor >= 0 && it.host.isNotBlank() }
        since = now
    }

    fun clear() { pending = null }
    val armed get() = pending != null

    fun take(restarting: Boolean, current: Editor?, now: Long): Boolean {
        val old = pending ?: return false
        clear()
        return restarting && current != null && now - since in 0L..1000L &&
            current.binding === old.binding && current.keyboard === old.keyboard &&
            current.session == old.session && current.host == old.host && current.id == old.id &&
            current.type == old.type && current.options == old.options && current.cursor == old.cursor &&
            current.key == old.key && current.movement == old.movement
    }
}
