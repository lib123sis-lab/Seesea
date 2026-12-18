/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.backup

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/**
 * P4 evidence: the fail-closed rollback contract of an interrupted native-file restore.
 *
 * These are host-side JVM tests: they validate journal verification, snapshot restoration and
 * quarantine of newly-created files. Real process death and fsync ordering still need a device,
 * which is why [BackupRestoreRollback.recover] refuses to proceed without a quiescence gate.
 */
class BackupRestoreRollbackTest {

    private lateinit var root: File
    private lateinit var live: File
    private lateinit var privateRoot: File
    private val sync = BackupRestoreJournal.DirectorySync { }
    private val identity = BackupRestoreRollback.QuiescenceGate { }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("rollback-test").toFile()
        live = File(root, "live").apply { mkdirs() }
        privateRoot = File(root, "snapshots").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun sha(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun target(name: String) = File(live, "data/pinyin/$name").apply {
        parentFile!!.mkdirs()
    }

    private fun journalFile() = File(privateRoot, BackupRestoreJournal.FILE_NAME)

    private fun entry(name: String, previous: String, incoming: String) =
        BackupRestoreJournal.Entry("pinyin-user", name, previous, incoming)

    private fun applyingPlan(id: UUID, entries: List<BackupRestoreJournal.Entry>) =
        BackupRestoreJournal.Plan.prepared(id, entries).next(BackupRestoreJournal.Stage.APPLYING)

    /** Mirrors the production lifecycle: PREPARED first, then APPLYING/COMMITTED transitions. */
    private fun persist(plan: BackupRestoreJournal.Plan) {
        var current = BackupRestoreJournal.Plan.prepared(plan.id, plan.entries)
        BackupRestoreJournal.saveAtomic(journalFile(), current, sync)
        while (current.stage != plan.stage) {
            val next = when (current.stage) {
                BackupRestoreJournal.Stage.PREPARED -> BackupRestoreJournal.Stage.APPLYING
                BackupRestoreJournal.Stage.APPLYING -> BackupRestoreJournal.Stage.COMMITTED
                BackupRestoreJournal.Stage.COMMITTED -> error("already committed")
            }
            current = current.next(next)
            BackupRestoreJournal.saveAtomic(journalFile(), current, sync)
        }
    }

    @Test
    fun restoresPreviousContentFromVerifiedSnapshot() {
        val id = UUID.randomUUID()
        val name = "user.dict"
        val old = "old-dictionary"; val incoming = "incoming-dictionary"
        val oldHash = sha(old); val incomingHash = sha(incoming)
        target(name).writeText(incoming)
        val snapshot = File(privateRoot, "$id/pinyin-user/$name")
        snapshot.parentFile!!.mkdirs()
        snapshot.writeText(old)
        val plan = applyingPlan(id, listOf(entry(name, oldHash, incomingHash)))
        persist(plan)

        val result = BackupRestoreRollback.recover(plan, journalFile(), live, privateRoot, sync, identity)

        assertEquals(1, result.restoredFiles)
        assertEquals(0, result.quarantinedNewFiles)
        assertEquals(old, target(name).readText())
    }

    @Test
    fun newlyCreatedFileIsQuarantinedNotDeleted() {
        val id = UUID.randomUUID()
        val name = "user.history"
        val incoming = "fresh"; val incomingHash = sha(incoming)
        target(name).writeText(incoming)
        val plan = applyingPlan(id, listOf(entry(name, "-", incomingHash)))
        persist(plan)

        val result = BackupRestoreRollback.recover(plan, journalFile(), live, privateRoot, sync, identity)

        assertEquals(0, result.restoredFiles)
        assertEquals(1, result.quarantinedNewFiles)
        assertFalse(target(name).exists())
        val quarantine = File(
            target(name).parentFile,
            ".fcitx-restore-rolled-back-$id-$name.quarantine"
        )
        assertTrue(quarantine.isFile)
        assertEquals(incoming, quarantine.readText())
    }

    @Test
    fun quiescenceGateFailureLeavesFilesUntouched() {
        val id = UUID.randomUUID()
        val name = "user.dict"
        val incoming = "incoming"
        target(name).writeText(incoming)
        val plan = applyingPlan(id, listOf(entry(name, sha("old"), sha(incoming))))
        persist(plan)
        val stopped = BackupRestoreRollback.QuiescenceGate { throw IOException("native writer running") }

        var failed = false
        try {
            BackupRestoreRollback.recover(plan, journalFile(), live, privateRoot, sync, stopped)
        } catch (expected: IOException) {
            failed = true
        }
        assertTrue(failed)
        assertEquals(incoming, target(name).readText())
    }

    @Test
    fun mismatchedJournalIsRejected() {
        val id = UUID.randomUUID()
        val name = "user.dict"
        target(name).writeText("incoming")
        val incomingHash = sha("incoming")
        val persisted = applyingPlan(id, listOf(entry(name, sha("old"), incomingHash)))
        persist(persisted)
        // Same transaction id, different target set: the journal on disk is authoritative.
        val forged = applyingPlan(id, listOf(entry("customphrase", sha("old"), incomingHash)))

        var failed = false
        try {
            BackupRestoreRollback.recover(forged, journalFile(), live, privateRoot, sync, identity)
        } catch (expected: IOException) {
            failed = true
        }
        assertTrue(failed)
        assertEquals("incoming", target(name).readText())
    }

    @Test
    fun committedJournalIsNeverRolledBack() {
        val id = UUID.randomUUID()
        val name = "user.dict"
        target(name).writeText("incoming")
        val plan = applyingPlan(id, listOf(entry(name, sha("old"), sha("incoming"))))
            .next(BackupRestoreJournal.Stage.COMMITTED)
        persist(plan)

        var failed = false
        try {
            BackupRestoreRollback.recover(plan, journalFile(), live, privateRoot, sync, identity)
        } catch (expected: IOException) {
            failed = true
        }
        assertTrue(failed)
        assertEquals("incoming", target(name).readText())
    }

    @Test
    fun snapshotRootInsideLiveRootIsRejected() {
        val id = UUID.randomUUID()
        val name = "user.dict"
        target(name).writeText("incoming")
        val plan = applyingPlan(id, listOf(entry(name, "-", sha("incoming"))))
        persist(plan)

        var failed = false
        try {
            BackupRestoreRollback.recover(plan, journalFile(), live, File(live, "nested"), sync, identity)
        } catch (expected: IOException) {
            failed = true
        }
        assertTrue(failed)
    }
}
