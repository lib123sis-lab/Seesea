// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

/** Visibility and touch behavior of the two keyboard drag handles, independent of shortcuts. */
enum class HandleMode {
    ENABLED, HIDDEN, OFF;

    companion object {
        internal val keys = setOf("heightHandle", "liftHandle")

        fun isHandle(key: KeyRef) = key.layout == "bar" && key.id in keys

        internal fun read(value: String?) = entries.firstOrNull { it.name == value } ?: ENABLED
    }
}
