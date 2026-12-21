// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

/** A partial echo does not acknowledge the full keyboard preview. */
internal object PendingSpelling {
    // While the engine catches up with a burst, it can still echo characters
    // erased by a virtual backspace. Never defer an unrelated composition.
    fun behind(typed: String, native: String, erasedFrom: String = ""): Boolean =
        typed.isNotEmpty() && native != typed &&
            (typed.startsWith(native) || erasedFrom.startsWith(native))

    fun erasedSource(typed: String, previous: String): String =
        if (previous.startsWith(typed)) previous else typed
}
