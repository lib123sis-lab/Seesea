// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CandidateSession
import org.fcitx.fcitx5.android.input.candidates.Layer
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.SnapshotItem
import org.fcitx.fcitx5.android.input.candidates.buildSnapshotItems

/** Publish the complete ranked frame before notifying the adapter or an expanded reader. */
internal class StripPublication {
    val session = CandidateSession()
    class Frame(val texts: Array<String>, val ids: IntArray, val total: Int, val items: List<SnapshotItem>)

    @Volatile var frame = empty
        private set
    var code = ""
        private set
    private var page = 0
    private var revision = -1L

    fun clear() {
        session.clear()
        frame = empty
        code = ""
        page = 0
        revision = -1L
    }

    fun publish(
        words: Array<String>, ids: IntArray, total: Int, email: List<String>,
        localSize: Int, digits: String?, preedit: String?, layer: (String, Int) -> Layer,
    ) {
        // Only the email row has already been paged. Its dropdown still needs every domain.
        val texts = if (email.isEmpty()) words else email.toTypedArray()
        val tickets = if (email.isEmpty()) ids else emailIndices(email.size)
        val items = buildSnapshotItems(texts, tickets, layer)
        val selectable = ArrayList<CandidateSession.Item>(words.size)
        for (i in words.indices) {
            if (ids[i] == NineKeyLocalCandidates.PLACEHOLDER_INDEX) continue
            val origin = if (ids[i] in -localSize..-1) CandidateSession.Origin.NINE_KEY_LOCAL
                else CandidateSession.Origin.ENGINE
            selectable.add(CandidateSession.Item(words[i], origin, i))
        }
        session.begin(digits, preedit, selectable)
        frame = Frame(texts, tickets, maxOf(total, email.size), items)
    }

    /** Unchanged text can have a new native ticket. */
    fun renewTickets(current: Long): Boolean {
        if (revision == current) return false
        revision = current
        return true
    }

    fun anchorAtStart(nextCode: String, nextPage: Int, normal: Boolean, headChanged: Boolean): Boolean {
        val scroll = page != nextPage || (normal && (code != nextCode || headChanged))
        page = nextPage
        code = nextCode
        return scroll
    }

    companion object {
        private val empty = Frame(emptyArray(), IntArray(0), 0, emptyList())

        /** The same domain keeps its global ticket on every page and in the dropdown. */
        fun emailIndices(size: Int, start: Int = 0) = IntArray(size) { EMAIL_INDEX_BASE - start - it }

        fun slice(words: Array<String>, ids: IntArray, range: IntRange) =
            StripEntries(words.copyOfRange(range.first, range.last + 1), ids.copyOfRange(range.first, range.last + 1))

        /** Keep focused sentence backups and their existing tickets. Only the verified prefix is new. */
        fun focusedPage(
            words: Array<String>, ids: IntArray, range: IntRange, focus: Set<String>,
            verified: List<String>, anchor: String, prefix: String?, favorite: (String) -> Boolean,
        ): StripEntries {
            val kept = range.filter { i ->
                words[i] != prefix && (i == 0 || words[i] in focus || words[i] in verified ||
                    ids[i] in learnedIndices || ids[i] == EMOJI_AUX_INDEX || isCommonIndex(ids[i]) || favorite(words[i]))
            }
            val result = StripEntries(words, ids)
            result.select(kept)
            if (prefix != null) {
                val pos = result.words.indexOf(anchor)
                val next = pos + 1
                val correction = result.ids.getOrNull(next)?.let(::isCommonIndex) == true
                if (pos >= 0) result.insert(if (correction) next + 1 else next, prefix, VERIFIED_SENTENCE_PREFIX_INDEX)
            }
            return result
        }
    }
}
