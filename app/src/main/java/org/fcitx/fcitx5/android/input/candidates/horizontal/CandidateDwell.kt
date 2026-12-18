// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

// The first item on the destination page has not been passed over.
internal class CandidateDwell {
    private data class Seen(val session: Long, val code: String, val page: Int, val word: String, val since: Long)
    private var previous: Seen? = null

    fun clear() { previous = null }

    fun observe(session: Long, code: String, page: Int, top: String?, now: Long): String? {
        if (top == null || code.isBlank()) {
            clear()
            return null
        }
        val last = previous
        val sameQuery = last != null && last.session == session && last.code == code
        if (sameQuery && last.page == page && last.word == top) return null
        previous = Seen(session, code, page, top, now)
        if (!sameQuery || last.page == page || last.word == top) return null
        return last.word.takeIf { now - last.since >= 800L }
    }
}
