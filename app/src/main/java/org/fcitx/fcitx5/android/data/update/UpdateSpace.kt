// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

internal object UpdateSpace {
    fun canRebuild(free: Long, apk: Long, patch: Long, allocated: Long): Boolean =
        apk > 0 && patch in 1 until apk && free >= apk &&
            free - apk >= patch - allocated.coerceIn(0L, patch)
}
