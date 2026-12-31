// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.SkipRow
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.FileStorage
import java.io.IOException

/** One immutable copy per changed key. A zero count is a deletion, never a usage row. */
internal class StoredChoice(val key: Key, row: Row?) {
    val count = row?.count ?: 0.0
    val used = row?.lastUsedMs ?: 0L
    val taps = row?.taps ?: 0
    val at = row?.lastTapMs ?: 0L

    fun usage(out: Appendable) {
        out.append(key.code).append('\t').append(key.word).append('\t')
            .append(count.toString()).append('\t').append(used.toString()).append('\n')
    }

    fun selection(out: Appendable) {
        if (taps > 0) out.append(key.code).append('\t').append(key.word).append('\t')
            .append(taps.toString()).append('\t').append(used.toString()).append('\t')
            .append(at.toString()).append('\n')
    }
}

/**
 * The three ordinary TSVs are the checkpoint. The atomic delta contains absolute usage and
 * taps for every key changed since that checkpoint, plus the small, bounded skip table.
 * A full delta supersedes all three files until they have all been replaced. Replaying after
 * a crash between renames cannot add a count twice or pair new usage with stale taps.
 */
internal class RankingJournal(
    private val usage: FileStorage,
    private val selections: FileStorage,
    private val passes: FileStorage
) {
    private val delta = usage.deltaStorage()
    private val touched = LinkedHashSet<Key>()
    private var full = false

    // Called only under the ranker lock. Bulk edits don't allocate a second set of all keys.
    fun touch(key: Key) {
        if (!full && touched.add(key) && touched.size >= 1024) rewriteAll()
    }

    fun rewriteAll() {
        full = true
        touched.clear()
    }

    fun reset() {
        touched.clear()
        full = false
    }

    class Batch(val all: Boolean, val values: List<StoredChoice>, val skips: String)

    fun capture(rows: Map<Key, Row>, skips: Map<Key, SkipRow>): Batch {
        val all = full || !usage.file.exists()
        val values = if (all) rows.map { (k, v) -> StoredChoice(k, v) }
            else touched.map { StoredChoice(it, rows[it]) }
        if (all) reset()
        return Batch(all, values, LearningTableCodec.serializeSkips(skips))
    }

    // Single writer. A failed checkpoint leaves the complete committed delta intact.
    fun save(batch: Batch) {
        delta.disk.writeBuffered { out ->
            out.append(if (batch.all) "full1\n" else "delta1\n")
            for (v in batch.values) {
                out.append(v.key.code).append('\t').append(v.key.word).append('\t')
                    .append(v.count.toString()).append('\t').append(v.used.toString()).append('\t')
                    .append(v.taps.toString()).append('\t').append(v.at.toString()).append('\n')
            }
            out.append("skips\n").append(batch.skips).append("end\n")
        }
        if (!batch.all) return
        usage.disk.writeBuffered { out -> batch.values.forEach { it.usage(out) } }
        selections.disk.writeBuffered { out -> batch.values.forEach { it.selection(out) } }
        passes.write(batch.skips)
        if (!delta.file.delete()) throw IOException("Cannot retire ranking checkpoint")
    }

    /** Validate the whole journal before the ranker publishes its index or accepts writes. */
    fun replay(index: LearnedWordIndex, skips: MutableMap<Key, SkipRow>, remember: (Key, Row, Int, Long) -> Unit) {
        reset()
        var header = false
        var skipTable = false
        var end = false
        delta.disk.forEachLine { line ->
            require(!end)
            when {
                !header -> {
                    when (line) {
                        "full1" -> { index.clear(); rewriteAll() }
                        "delta1" -> require(usage.file.isFile)
                        else -> throw IOException("Unknown ranking journal")
                    }
                    header = true
                    skips.clear()
                }
                line == "skips" && !skipTable -> skipTable = true
                line == "end" && skipTable -> end = true
                else -> {
                    val p = line.split('\t', limit = 7)
                    require(p.size == (if (skipTable) 4 else 6) && p[0].isNotBlank() && p[1].isNotBlank())
                    val key = Key(p[0], p[1])
                    val used = p[3].toLong()
                    require(used >= 0)
                    if (skipTable) {
                        val count = p[2].toInt()
                        require(count > 0 && skips.put(key, SkipRow(count, used)) == null)
                        require(skips.size <= UserCandidateRanker.MAX_SKIP_ROWS)
                    } else {
                        val count = p[2].toDouble()
                        val taps = p[4].toInt()
                        val at = p[5].toLong()
                        require(count.isFinite() && count >= 0 && taps in 0..255 && at >= 0)
                        touch(key)
                        index.removeRowLocked(key)
                        if (count > 0) {
                            val row = Row(count, used)
                            index.addRowLocked(key, row)
                            if (taps > 0) remember(key, row, taps, at)
                        }
                    }
                }
            }
        }
        if (delta.file.exists()) require(end)
    }
}
