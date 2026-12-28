// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

/** In-memory input codes only. An editor change (including translation routing) ends ownership. */
internal class KeyboardDrafts {
    private var session: Long? = null
    private val codes = mutableMapOf<String, String>()

    fun save(editor: Long, layout: String, code: String) {
        if (editor != session) clear()
        session = editor
        if (code.isEmpty()) codes.remove(layout) else codes[layout] = code
    }

    fun get(editor: Long, layout: String): String {
        if (editor != session) clear()
        return codes[layout].orEmpty()
    }

    fun clear() {
        codes.clear()
        session = null
    }
}
