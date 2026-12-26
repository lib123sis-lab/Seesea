// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Per-render snapshots only. Never retain a page's click indices or editor across frames. */
internal class StripFrameLookups(
    private val lookup: (String) -> List<String>,
    private val loadPins: (String) -> List<String>,
) {
    private val spelled = HashMap<String, List<String>>(4)
    private val pinned = HashMap<String, List<String>>(2)

    fun words(code: String): List<String> = spelled.getOrPut(code) { lookup(code) }

    fun pins(code: String): List<String> =
        if (code.isEmpty()) emptyList() else pinned.getOrPut(code) { loadPins(code) }

    fun favorites(code: String, sessionPins: Set<String>): Set<String> {
        val stored = pins(code)
        return if (sessionPins.isEmpty()) stored.toSet() else sessionPins + stored
    }
}
