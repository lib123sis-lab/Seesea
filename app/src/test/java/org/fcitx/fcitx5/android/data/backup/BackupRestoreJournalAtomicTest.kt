// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

/** REL-6: crash-safety contract for the restore journal on the host JVM. */
class BackupRestoreJournalAtomicTest {

    private lateinit var dir: File
    private lateinit var journal: File
    private val sha = "a".repeat(64)
    private val sync = BackupRestoreJournal.DirectorySync { }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("journal-test").toFile()
        journal = File(dir, BackupRestoreJournal.FILE_NAME)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun plan(stage: BackupRestoreJournal.Stage = BackupRestoreJournal.Stage.PREPARED): BackupRestoreJournal.Plan {
        val prepared = BackupRestoreJournal.Plan.prepared(
            UUID.fromString("11111111-2222-3333-4444-555555555555"),
            listOf(BackupRestoreJournal.Entry("pinyin-user", "user.dict", "-", sha))
        )
        return when (stage) {
            BackupRestoreJournal.Stage.PREPARED -> prepared
            BackupRestoreJournal.Stage.APPLYING -> prepared.next(BackupRestoreJournal.Stage.APPLYING)
            BackupRestoreJournal.Stage.COMMITTED -> prepared.next(BackupRestoreJournal.Stage.APPLYING)
                .next(BackupRestoreJournal.Stage.COMMITTED)
        }
    }

    @Test
    fun firstWriteMustStartPrepared() {
        assertThrows(IOException::class.java) {
            BackupRestoreJournal.saveAtomic(journal, plan(BackupRestoreJournal.Stage.APPLYING), sync)
        }
        assertTrue(!journal.exists())
    }

    @Test
    fun stageCannotJumpOverApplying() {
        BackupRestoreJournal.saveAtomic(journal, plan(), sync)
        assertThrows(IOException::class.java) {
            BackupRestoreJournal.saveAtomic(journal, plan(BackupRestoreJournal.Stage.COMMITTED), sync)
        }
    }

    @Test
    fun truncatesTailIsRejectedOnRead() {
        BackupRestoreJournal.saveAtomic(journal, plan(), sync)
        val bytes = journal.readBytes()
        journal.writeBytes(bytes.copyOf(bytes.size - 1))
        assertThrows(IOException::class.java) { BackupRestoreJournal.read(journal) }
    }

    @Test
    fun duplicateTargetsRejectedBeforeAnyWrite() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupRestoreJournal.Plan.prepared(
                UUID.randomUUID(),
                listOf(
                    BackupRestoreJournal.Entry("pinyin-user", "user.dict", "-", sha),
                    BackupRestoreJournal.Entry("pinyin-user", "user.dict", "-", sha)
                )
            )
        }
    }

    @Test
    fun idempotentRewriteKeepsSingleJournal() {
        BackupRestoreJournal.saveAtomic(journal, plan(), sync)
        BackupRestoreJournal.saveAtomic(journal, plan(), sync)
        assertEquals(backupPlanId, BackupRestoreJournal.read(journal).id.toString())
        assertEquals(1, dir.listFiles()!!.count { it.name == BackupRestoreJournal.FILE_NAME })
    }

    private val backupPlanId = "11111111-2222-3333-4444-555555555555"
}