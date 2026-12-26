// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot

internal object LetterBindingRefresh {
    /** A mixed edit must refresh all affected controls, including any outside the letter rows. */
    fun changedKeys(
        old: Map<KeySlot, KeyBinding>, next: Map<KeySlot, KeyBinding>
    ): Set<KeyRef>? {
        val result = mutableSetOf<KeyRef>()
        for (slot in old.keys + next.keys) {
            if (old[slot] == next[slot]) continue
            val key = slot.key
            val layout = KeyLayout.forMode(key.layout) ?: return null
            if (layout == KeyLayout.NINE || layout == KeyLayout.STROKE ||
                key.id.singleOrNull()?.isLetter() != true) return null
            result += key
        }
        return result
    }
}
