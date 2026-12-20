// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

/** A partial echo does not acknowledge the full keyboard preview. */
internal object PendingSpelling {
    fun behind(typed: String, native: String): Boolean =
        typed.isNotEmpty() && native.length < typed.length && typed.startsWith(native)
}
