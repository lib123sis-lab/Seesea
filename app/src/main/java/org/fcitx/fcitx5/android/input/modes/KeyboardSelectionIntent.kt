// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode

/** Main thread only. Transfers a user choice across editor changes, never a connection or text. */
internal class KeyboardSelectionIntent {
    private var origin: KeyboardMode? = null
    private var target: KeyboardMode? = null

    fun request(previous: KeyboardMode, next: KeyboardMode) {
        if (origin == null) origin = previous
        target = next
    }

    fun resolve(saved: KeyboardMode, enabled: Collection<String>): KeyboardMode {
        val next = target ?: return saved
        if (saved == origin && next.id in enabled) return next
        complete(next)
        return saved
    }

    fun awaiting(mode: KeyboardMode) = mode == target

    fun complete(mode: KeyboardMode) {
        if (!awaiting(mode)) return
        origin = null
        target = null
    }
}
