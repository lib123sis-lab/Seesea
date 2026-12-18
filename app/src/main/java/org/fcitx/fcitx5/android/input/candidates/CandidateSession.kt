/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.input.candidates

/**
 * The single owner of "what candidates the user is currently looking at, and what
 * committing one of them means".
 *
 * Before this class existed the same state was spread over three places: the libime
 * composing text, [NineKeyLocalCandidates], and the strip adapter's own snapshot. Every
 * consumer refreshed itself independently, so a stale tap could commit text from a page
 * the user had already left, and a cleared preedit could resurrect an old chip.
 *
 * The session is deliberately a small, synchronous, dependency-free state machine:
 *
 *  * [begin] opens a new session and invalidates everything older. The returned token is
 *    the only thing a later tap may present.
 *  * [commit] accepts a token plus an index and either returns the item to commit, or
 *    `null` when the token is stale. A successful commit closes the session as well: the
 *    page has been consumed and must not accept a second tap. Callers must treat `null` as
 *    "the user's tap belongs to a page that no longer exists" and must not commit anything
 *    from the session.
 *  * [clear] closes the session; a later [commit] with any older token returns `null`.
 *
 * The class is safe to use from the main thread only; it is intentionally not a Flow or a
 * coroutine-aware component so that tests can drive it deterministically.
 */
class CandidateSession {

    /** Where a candidate came from. Kept explicit so callers never guess. */
    enum class Origin {
        /** libime engine page (26-key, or nine-key when the engine has something to say). */
        ENGINE,

        /** Nine-key local dictionary / index / full-pinyin scan. */
        NINE_KEY_LOCAL,

        /** Personal learning records (R1 reorder, alias hits). */
        LEARNED,

        /** Address book / contact names (三.3: interface only until the provider ships). */
        CONTACT,

        /** Clipboard history snippets (三.3: interface only until the provider ships). */
        CLIPBOARD,

        /** Emoji / kaomoji suggestions (三.3: interface only until the provider ships). */
        EMOJI,
    }

    /**
     * One candidate row.
     *
     * @param text what gets committed
     * @param origin which source produced it
     * @param rank position inside its own source, before any cross-source merge
     */
    data class Item(
        val text: String,
        val origin: Origin,
        val rank: Int = 0,
    )

    /**
     * Immutable view of the session, safe to hand to UI code.
     *
     * @param token monotonic session id; pass back to [commit]
     * @param code nine-key digit code, or null outside nine-key input
     * @param preedit the composition the candidates belong to, used for stale checks
     */
    data class Snapshot(
        val token: Long,
        val code: String?,
        val preedit: String?,
        val items: List<Item>,
    ) {
        fun isEmpty(): Boolean = items.isEmpty()

        fun indexOf(text: String): Int = items.indexOfFirst { it.text == text }
    }

    private var nextToken = 0L
    private var current = Snapshot(0L, null, null, emptyList())

    /** Number of taps rejected because they belonged to an older session. Diagnostics only. */
    var staleTaps: Int = 0
        private set

    /** Number of commits actually accepted. Diagnostics only. */
    var acceptedCommits: Int = 0
        private set

    fun current(): Snapshot = current

    /**
     * Starts a new session. Any token handed out by an earlier [begin] is now stale.
     */
    fun begin(code: String?, preedit: String?, items: List<Item>): Snapshot {
        nextToken += 1
        current = Snapshot(nextToken, code, preedit, items.toList())
        return current
    }

    /**
     * Accepts a tap identified by [token] and [index].
     *
     * A commit is terminal: the render the user tapped is consumed, so every token handed out
     * before it is stale afterwards. That is what stops a second tap on the same (already
     * committed) page from resurrecting text the user has moved past.
     *
     * @return the item the caller must commit, or `null` when the tap is stale, the index is
     *         out of range, or the session was cleared meanwhile.
     */
    fun commit(token: Long, index: Int): Item? {
        if (token != current.token || token == 0L) {
            staleTaps += 1
            return null
        }
        val item = current.items.getOrNull(index) ?: run {
            staleTaps += 1
            return null
        }
        acceptedCommits += 1
        nextToken += 1
        current = Snapshot(nextToken, null, null, emptyList())
        return item
    }

    /**
     * Convenience for UI layers that only know the visible text.
     *
     * A text that no longer exists in the current session is treated as stale, even if the
     * token still matches: the strip may have been re-rendered between the tap and the
     * commit.
     */
    fun commit(token: Long, text: String): Item? = commit(token, current.indexOf(text))

    /** Closes the session; every older token becomes stale. */
    fun clear() {
        nextToken += 1
        current = Snapshot(nextToken, null, null, emptyList())
    }

    /** True when [token] still refers to the live session. */
    fun isLive(token: Long): Boolean = token != 0L && token == current.token
}
