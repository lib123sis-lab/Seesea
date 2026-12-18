// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.learning.CorrectionLearning
import org.fcitx.fcitx5.android.data.learning.CorrectionLearningFile

import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.input.learning.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BackupLearningStateTest {
    @get:Rule val temp = TemporaryFolder()

    @org.junit.Before fun installContract() { CorrectionLearningBootstrap.install() }
    private fun prepared(bytes: ByteArray): BackupImportPreparation.Prepared {
        val file = temp.newFile().apply { writeBytes(bytes) }
        val zip = ByteArrayOutputStream()
        BackupArchive.write(zip, BackupMetadata("org.example.ime", "test", 432, 1000),
            setOf(BackupModule.USER_CONTENT), listOf(BackupSource(BackupRoot.LEARNING_STATE, "state.bin", file)))
        return BackupImportPreparation.prepare(ByteArrayInputStream(zip.toByteArray()), temp.newFolder(), "org.example.ime")
    }
    @Test fun realZipRestoresLearningAndRejectsObsoleteWriterWithoutNativeFingerprint() {
        val now = System.currentTimeMillis()
        val model = CorrectionLearning()
        model.committed("zaijian", "再见", CorrectionLearning.Snapshot("今天", 0, 2),
            CorrectionLearning.Snapshot("今天再见", 0, 4), 1000, emptySet())
        prepared(model.toState(now, 1000)).use { input ->
            assertEquals(1, BackupLearningState.readPayload(input.reinspect()).records)
            val backend = object : CorrectionLearningFile.Backend {
                var bytes: ByteArray? = null
                override fun read() = bytes?.clone()
                override fun writeAtomic(value: ByteArray) { bytes = value.clone() }
            }
            val store = CorrectionLearningFile(backend, PersonalRestoreWriteGate())
            val previous = store.load(now, 2000)
            store.restore(BackupLearningState.readPayload(input.reinspect()).bytes, System.currentTimeMillis(), 2000)
            assertFalse(previous.isCurrent)
            assertThrows(java.io.IOException::class.java) { store.save(previous, now, 2000) }
            assertEquals(1, store.load(System.currentTimeMillis(), 3000).model.recordCount())
        }
    }
    @Test fun tamperingAfterInspectionCannotBecomeRestorePayload() {
        prepared(CorrectionLearning().toState(System.currentTimeMillis(), 0)).use { input ->
            val inspected = input.reinspect()
            inspected.files.values.single().appendBytes(byteArrayOf(1))
            assertThrows(Exception::class.java) { BackupLearningState.readPayload(inspected) }
            assertThrows(Exception::class.java) { input.reinspect() }
        }
    }
    @Test fun validArchiveHashDoesNotAuthorizeUnknownStateFormat() {
        prepared(ByteArray(80)).use { input ->
            assertThrows(Exception::class.java) { BackupLearningState.readPayload(input.reinspect()) }
        }
    }
    @Test fun expiredEvidenceDoesNotRegainWeightOnImport() {
        val model = CorrectionLearning()
        val old = System.currentTimeMillis() - 8L * 86_400_000
        model.committed("zaijian", "再见", CorrectionLearning.Snapshot("今天", 0, 2),
            CorrectionLearning.Snapshot("今天再见", 0, 4), 1000, emptySet())
        prepared(model.toState(old, 1000)).use { input ->
            assertEquals(0, BackupLearningState.readPayload(input.reinspect()).records)
        }
    }
}
