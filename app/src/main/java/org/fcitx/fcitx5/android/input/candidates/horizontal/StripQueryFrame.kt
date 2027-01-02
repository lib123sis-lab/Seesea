// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Panel and native list events can arrive in either order, many times per frame.
 * Keep only the last panel spelling. Word queries read the latest engine total. */
internal class StripQueryFrame {
    private var dirty = false
    private var superseded = false

    /** Cancel only once per burst. Backspace may return to the old spelling
     * without the engine publishing another panel, so keep a refresh pending. */
    fun previewAhead(): Boolean {
        if (superseded) return false
        superseded = true
        dirty = true
        return true
    }
    private var panelCode: String? = null

    fun panel(raw: String) {
        panelCode = raw
        dirty = true
    }

    fun candidates() { dirty = true }

    fun reset() {
        superseded = false
        panelCode = null
        dirty = false
    }

    fun flush(code: String, names: (String) -> Unit, words: (String) -> Unit) {
        if (!dirty) return
        val latest = panelCode
        reset()
        if (latest != null) names(latest)
        words(code)
    }
}
