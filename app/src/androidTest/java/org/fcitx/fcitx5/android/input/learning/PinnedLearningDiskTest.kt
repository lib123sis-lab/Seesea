// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import org.fcitx.fcitx5.android.data.learning.AndroidLearningEvidenceStorage
import org.fcitx.fcitx5.android.data.learning.CorrectionLearning
import org.fcitx.fcitx5.android.data.learning.CorrectionLearningFile

import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class PinnedLearningDiskTest {
    @Test fun nativePinSurvivesLearningReset() {
        org.junit.Assume.assumeTrue(NativePinnedStore.available())
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.canonicalFile
        val dir = File(cache, "native-pin-test-" + UUID.randomUUID())
        check(dir.mkdir())
        try {
            val key = "zaijian|在见|再见|" + "0123456789abcdef".repeat(4)
            val model = CorrectionLearning()
            assertTrue(model.pin(key, 1000L))
            assertTrue(NativePinnedStore.sync(dir.path, model.pinnedKeys()))
            assertTrue(NativePinnedStore.isPinned(dir.path, key))
            assertTrue(File(dir, "pinned-c2.txt").readLines().contains("learned|$key"))
            model.clear()
            assertEquals(listOf(key), NativePinnedStore.pinnedKeys(dir.path))
            assertTrue(NativePinnedStore.sync(dir.path, model.pinnedKeys()))
            assertTrue(NativePinnedStore.isPinned(dir.path, key))
            assertTrue(model.unpin(key))
            assertTrue(NativePinnedStore.sync(dir.path, model.pinnedKeys()))
            assertTrue(NativePinnedStore.pinnedKeys(dir.path).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun clearThenReopenPreservesOnlyPinnedCorrection() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.canonicalFile
        val dir = File(cache, "pin-test-" + UUID.randomUUID())
        check(dir.mkdir())
        try {
            fun open() = CorrectionLearningFile(
                AndroidLearningEvidenceStorage.AtomicBackend(File(dir, "test.bin")),
                PersonalRestoreWriteGate.APP
            )
            val key = "zaijian|在见|再见|" + "0123456789abcdef".repeat(4)
            val store = open()
            val initial = store.load(100000L, 1000L)
            assertTrue(initial.model.pin(key, 1000L))
            initial.model.committed(
                "zaijian", "在见", CorrectionLearning.Snapshot("今天", 0, 2),
                CorrectionLearning.Snapshot("今天在见", 0, 4), 2000L, emptySet()
            )
            assertEquals(1, initial.model.recordCount())
            assertTrue(store.save(initial, 101000L, 2000L))
            val next = open()
            val loaded = next.load(102000L, 3000L)
            assertTrue(loaded.model.pinned(key))
            assertEquals(1, loaded.model.recordCount())
            loaded.model.clear()
            assertTrue(next.save(loaded, 103000L, 4000L))
            val reopened = open().load(104000L, 5000L).model
            assertEquals(listOf(key), reopened.pinnedKeys())
            assertEquals(0, reopened.recordCount())
        } finally {
            dir.deleteRecursively()
        }
    }
}
