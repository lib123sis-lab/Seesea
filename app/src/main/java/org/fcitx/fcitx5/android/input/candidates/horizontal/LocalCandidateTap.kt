// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Main-thread binding. A re-ranked list is OK, a different composition is not. */
internal class LocalCandidateTap(
    private val editor: Any?, private val session: Long, private val edit: Long,
    private val code: String?, private val reading: String?, private val preview: String?
) {
    private var used = false

    fun consume(connection: Any?, owner: Long, generation: Long, digits: String?,
                spelling: String?, shown: String?): Boolean {
        if (used) return false
        used = true
        return editor != null && editor === connection && session == owner && edit == generation &&
            code == digits && reading == spelling && preview == shown
    }
}
