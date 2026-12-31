// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.ranking.LearningRecords
import org.fcitx.fcitx5.android.data.ranking.RankingBackupIO
import org.fcitx.fcitx5.android.data.ranking.RankingFeedback
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import java.io.File
import java.io.Writer

/** Same entry names and schema for full, incremental and legacy archives. */
internal object BackupRanking {
    fun limit(name: String) = when (name) {
        "usage.tsv", RankingFeedback.SELECTIONS, "learning-summary.csv", "learning-aliases.tsv" ->
            UserCandidateRanker.MAX_IMPORT_BYTES
        else -> 32 * 1024 * 1024
    }

    /** Stream the six files from a single detached snapshot. The archive still hashes twice. */
    fun stage(directory: File, ranker: UserCandidateRanker, now: Long, factor: Double,
              checkCancelled: () -> Unit): List<BackupSource> {
        val sources = mutableListOf<BackupSource>()
        fun write(name: String, block: (Writer) -> Unit) {
            checkCancelled()
            val file = File(directory, name)
            file.outputStream().use { RankingBackupIO.write(it, limit(name), checkCancelled, block) }
            sources.add(BackupSource(BackupRoot.USER_RANKING, name, file))
        }
        val snapshot = ranker.backupSnapshot()
        require(snapshot.choices.size <= UserCandidateRanker.MAX_IMPORT_ROWS) { "学习记录数量过多" }
        write("usage.tsv") { out ->
            for (row in snapshot.choices) {
                RankingBackupIO.validate(row)
                row.usage(out)
            }
        }
        write(RankingFeedback.SELECTIONS) { out -> snapshot.choices.forEach { it.selection(out) } }
        write(RankingFeedback.SKIPS) { it.write(snapshot.skips) }
        val entries = snapshot.entries
        write("learning-summary.csv") { LearningRecords.writeSummary(entries, it) }
        var shared = 0
        write("learning-aliases.tsv") { shared = LearningRecords.writeAliases(entries, it) }
        val stats = LearningRecords.Stats(
            entries.count { LearningRecords.layoutOf(it.code) == LearningRecords.Layout.ALPHABET },
            entries.count { LearningRecords.layoutOf(it.code) == LearningRecords.Layout.NINE_KEY },
            shared, entries.size
        )
        write("learning-meta.json") { it.write(LearningRecords.metaJson(stats, now, factor).decodeToString()) }
        return sources
    }
}
