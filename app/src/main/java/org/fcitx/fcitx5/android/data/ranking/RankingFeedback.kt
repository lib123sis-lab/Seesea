// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.SkipRow

/** Validate feedback against the usage snapshot before modifying any live records. */
internal class RankingFeedback private constructor(
    val selections: Map<Key, Selection>,
    val skips: Map<Key, SkipRow>
) {
    data class Selection(val count: Int, val used: Long, val at: Long)

    companion object {
        const val SELECTIONS = "selections.tsv"
        const val SKIPS = "skips.tsv"

        fun parse(entries: List<UserCandidateRanker.Entry>, taps: String, passes: String) =
            parse(entries, taps.lineSequence(), passes.lineSequence())

        fun parse(entries: List<UserCandidateRanker.Entry>, taps: Sequence<String>, passes: Sequence<String>): RankingFeedback {
            val selections = mutableMapOf<Key, Selection>()
            val skips = mutableMapOf<Key, SkipRow>()
            for (line in taps.filter { it.isNotEmpty() }) {
                require(selections.size < entries.size)
                val p = line.split('\t', limit = 6)
                require(p.size == 5)
                val key = Key(p[0], p[1])
                val selection = Selection(p[2].toInt(), p[3].toLong(), p[4].toLong())
                require(selection.count in 1..255 && selection.at >= 0)
                require(selections.put(key, selection) == null)
            }
            // Parsed usage rows are unique. Probe the sparse selection map rather than allocating
            // a second map of every historical usage key and its boxed timestamp.
            if (selections.isNotEmpty()) {
                var matched = 0
                for (entry in entries) {
                    val tap = selections[Key(entry.code, entry.word)] ?: continue
                    require(tap.used == entry.lastUsedMs)
                    matched++
                }
                require(matched == selections.size)
            }
            for (line in passes.filter { it.isNotEmpty() }) {
                val p = line.split('\t', limit = 5)
                require(p.size == 4 && p[0].isNotBlank() && p[1].isNotBlank())
                val skip = SkipRow(p[2].toInt(), p[3].toLong())
                require(skip.skips > 0 && skip.lastAtMs >= 0)
                require(skips.put(Key(p[0], p[1]), skip) == null)
                require(skips.size <= UserCandidateRanker.MAX_SKIP_ROWS)
            }
            return RankingFeedback(selections, skips)
        }
    }
}
