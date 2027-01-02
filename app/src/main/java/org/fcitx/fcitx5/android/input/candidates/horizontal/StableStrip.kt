// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Move a word and its current ticket together. Do not mutate adapter-owned snapshots. */
internal object StripPromotion {
    /** Keep the full repeat first. Prefer existing shorter repeats over mixed homophones.
     * Never synthesize a prefix ticket: selecting one must consume only its own syllables. */
    fun repeatBackups(code: String, words: Array<String>, ids: IntArray): Pair<Array<String>, IntArray> {
        val head = words.firstOrNull() ?: return words to ids
        if (head.length !in 3..12 || head[0] !in '㐀'..'鿿' || !head.all { it == head[0] } ||
            code.length % head.length != 0 || ids.size != words.size
        ) return words to ids
        val step = code.length / head.length
        if (step !in 2..6 || !code.all { it in 'a'..'z' } ||
            (step until code.length).any { code[it] != code[it % step] }
        ) return words to ids
        var ranked = words to ids
        var slot = 1
        for (n in head.lastIndex downTo 1) {
            val at = ranked.first.indexOf(head.take(n))
            if (at < slot) continue
            ranked = move(ranked.first, ranked.second, at, slot)
            if (++slot > 2) break
        }
        return ranked
    }

    fun move(
        words: Array<String>, tickets: IntArray, from: Int, to: Int
    ): Pair<Array<String>, IntArray> {
        if (words.size != tickets.size || from !in words.indices || to !in 0 until from) return words to tickets
        val moved = words.copyOf()
        val ids = tickets.copyOf()
        words.copyInto(moved, to + 1, to, from)
        tickets.copyInto(ids, to + 1, to, from)
        moved[to] = words[from]
        ids[to] = tickets[from]
        return moved to ids
    }
}

/** Keep the first visible words still while deferred scorers finish for this engine page.
 * Always use the current frame's selection indices, even for a word whose source changed. */
internal class StableStrip {
    private var previousCode = ""
    private var previousPage: Array<String>? = null
    private var prefix = emptyList<String>()
    private var published = false

    fun reset() {
        previousCode = ""
        previousPage = null
        prefix = emptyList()
        published = false
    }

    // Called after learned choices, explicit pins and auxiliary corrections.
    // Remember the viewport the user saw, never an intermediate scorer result.
    fun displayed(code: String, words: Array<String>) {
        if (previousCode != code || previousPage == null) return
        if (words.isEmpty()) return reset()
        published = true
        val size = minOf(16, words.size)
        if (prefix.size != size || prefix.indices.any { prefix[it] != words[it] })
            prefix = words.take(size)
    }

    fun apply(code: String, engine: Array<String>, words: Array<String>, indices: IntArray,
              visible: Int = 0, authoritativeHead: String? = null) {
        if (code.isEmpty() || words.isEmpty() || indices.size != words.size) {
            reset()
            return
        }
        // The engine may replace its page while resolving the same reading. A measured
        // viewport can survive that change. Never retain a stale commit ticket.
        // Before the first layout, a late frame may append a guessed suffix or
        // fall back to a prefix. Hold just the selectable head, never a stale ID.
        val head = prefix.firstOrNull()
        val first = words[0]
        val holdHead = visible <= 0 && previousCode == code && authoritativeHead == null &&
            head != null && head.length >= 2 && first != head &&
            (first.startsWith(head) || published && isPartialHead(head, first)) && head in words
        // A complete local reading can be drawn between panel and native page.
        // Empty engine arrays alone say nothing about whether two local rankings agree.
        val samePage = engine.isNotEmpty() && previousPage.contentEquals(engine)
        if (previousCode == code && (visible > 0 || holdHead || samePage) &&
            (authoritativeHead == null || prefix.firstOrNull() == authoritativeHead)) {
            var next = 0
            val keep = if (visible > 0) visible else if (holdHead) 1 else 4
            for (i in 0 until minOf(prefix.size, keep)) {
                val word = prefix[i]
                val at = words.indexOf(word)
                if (at < next) continue
                if (at > next) {
                    val ticket = indices[at]
                    words.copyInto(words, next + 1, next, at)
                    indices.copyInto(indices, next + 1, next, at)
                    words[next] = word
                    indices[next] = ticket
                }
                next++
            }
        }
        previousPage = engine.copyOf()
        previousCode = code
        prefix = words.take(16)
        published = false
    }

    private fun isPartialHead(before: String, after: String): Boolean =
        after.length in 1 until before.length && before.all { it in '㐀'..'鿿' } &&
            (before.startsWith(after) || (after.length == 1 && after[0] in '㐀'..'鿿'))
}
