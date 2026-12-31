// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.ranking.LearningRecords
import org.fcitx.fcitx5.android.data.ranking.RankingBackupIO
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Kind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException

class RankingArchiveTest {
    @get:Rule val root = TemporaryFolder()
    private val metadata = BackupMetadata("org.example.keyboard", "0.81", 1762L, 600L)
    private fun ranker() = UserCandidateRanker(object : UserCandidateRanker.Storage {
        override fun read() = null
        override fun write(content: String) = Unit
    }, clock = { 600L })

    @Test fun oneSnapshotMatchesLegacyContentsAndReassemblesFromAnAutomaticDelta() {
        val source = ranker()
        repeat(2) { source.record("星", "xing", Kind.SELECT, alias = "9464") }
        source.record("一,二", "yi", Kind.AUTO_COMMIT)
        source.recordSkip("xing", "形")
        val before = source.backupSnapshot()
        val cache = root.newFolder()
        val external = root.newFolder()
        fun make(previous: BackupPrevious? = null) = BackupExportPreparation.prepare(
            external, cache, metadata, setOf(BackupModule.USER_CONTENT),
            { error("no preferences") }, { error("no inventory") }, ranking = source, previous = previous)
        make().use { full ->
            val parent = BackupParent("fcitx5-auto-20261201-120000.zip",
                BackupArchive.hash(full.archive, Long.MAX_VALUE).second, full.archive.length())
            make(BackupPrevious(parent, full.manifest)).use { delta ->
                assertEquals(full.manifest, delta.manifest)
                BackupImportPreparation.prepare(delta.archive.inputStream(), cache, metadata.applicationId,
                    lookup = { full.archive.inputStream() }).use { session ->
                    val restored = session.reinspect()
                    assertEquals(full.manifest, restored.manifest)
                    fun read(name: String) = restored.files.getValue("entries/user-ranking/$name").readBytes()
                    assertEquals(before.usage, read("usage.tsv").decodeToString())
                    assertEquals(before.selections, read("selections.tsv").decodeToString())
                    assertEquals(before.skips, read("skips.tsv").decodeToString())
                    assertArrayEquals(LearningRecords.summaryCsv(before.entries), read("learning-summary.csv"))
                    assertArrayEquals(LearningRecords.aliasTsv(before.entries), read("learning-aliases.tsv"))
                    assertArrayEquals(LearningRecords.metaJson(before.entries, 600L, 1.0), read("learning-meta.json"))
                    val plan = AndroidLearningDataRestore.plan(restored, null)
                    assertFalse(plan.summedCounts)
                    val target = ranker()
                    repeat(2) { target.merge(plan.entries); target.mergeFeedback(requireNotNull(plan.feedback)) }
                    assertEquals(before.usage, target.backupSnapshot().usage)
                    assertEquals("星", target.selectionSlots("xing")?.first)
                    assertEquals(1, target.skipCount("xing", "形"))
                    restored.files.getValue("entries/user-ranking/usage.tsv").appendText("damage")
                    assertThrows(IllegalArgumentException::class.java) { session.reinspect() }
                }
            }
        }
        assertTrue(cache.list().orEmpty().isEmpty())
    }

    @Test fun oldAndNewByteBudgetsApplyToTheCorrectEntryOnly() {
        fun accepts(name: String, bytes: Long) = runCatching {
            val entry = BackupEntry(BackupRoot.USER_RANKING, name, bytes, "0".repeat(64))
            BackupSchema.validate(BackupManifest(1, metadata, listOf(BackupModule.USER_CONTENT),
                listOf(entry)), metadata.applicationId, metadata.versionCode)
        }.isSuccess
        val old = 32L * 1024 * 1024
        for (name in listOf("usage.tsv", "selections.tsv", "learning-summary.csv", "learning-aliases.tsv")) {
            assertTrue(accepts(name, old + 1))
            assertTrue(accepts(name, BackupRanking.limit(name).toLong()))
            assertFalse(accepts(name, BackupRanking.limit(name) + 1L))
        }
        assertFalse(accepts("skips.tsv", old + 1))
        assertFalse(accepts("learning-meta.json", old + 1))
        assertFalse(accepts("unknown.tsv", 1))
    }

    @Test fun streamRejectsMalformedUtf8AndCountsBytesNotCharacters() {
        assertThrows(IOException::class.java) {
            RankingBackupIO.read(byteArrayOf(0xc3.toByte(), 0x28).inputStream()) { it.toList() }
        }
        val output = ByteArrayOutputStream()
        RankingBackupIO.write(output, 3) { it.write("星") }
        assertEquals(3, output.size())
        assertThrows(IllegalArgumentException::class.java) {
            RankingBackupIO.write(output, 2) { it.write("星") }
        }
        assertEquals(3, output.size())
        assertThrows(IllegalArgumentException::class.java) {
            RankingBackupIO.read("a".repeat(1024 * 1024 + 1).byteInputStream()) { it.toList() }
        }
    }

    @Test fun interruptedStreamCleansStagingWithoutTouchingLearning() {
        val source = ranker()
        source.record("星", "xing", Kind.SELECT)
        val cache = root.newFolder()
        assertThrows(IOException::class.java) {
            BackupExportPreparation.prepare(root.newFolder(), cache, metadata, setOf(BackupModule.USER_CONTENT),
                { error("no settings") }, { error("no inventory") }, ranking = source, checkCancelled = {
                    if (cache.listFiles().orEmpty().any { it.resolve("usage.tsv").exists() })
                        throw IOException("synthetic interrupted export")
                })
        }
        assertTrue(cache.list().orEmpty().isEmpty())
        assertEquals(1, source.entries().size)
    }
}
