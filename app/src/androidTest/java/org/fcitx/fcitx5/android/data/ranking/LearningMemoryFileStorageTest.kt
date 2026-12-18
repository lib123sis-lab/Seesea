// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** Real Android atomic rename, isolated from the app's personal learning database. */
class LearningMemoryFileStorageTest {
    @Test fun writesReplacePriorDataAndReopenWithoutTouchingPersonalStorage() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val root = File(cache, "learning-memory-test-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val file = File(root, "personal.tsv")
            val storage = LearningMemory.FileStorage(file)
            storage.write("fixture.pkg\t合成甲\t1.0\t1000\n")
            storage.write("fixture.pkg\t合成乙\t2.0\t2000\n")
            assertEquals("fixture.pkg\t合成乙\t2.0\t2000\n", storage.read())
            assertFalse(File(root, "personal.tsv.tmp").exists())
        } finally {
            assertTrue(root.deleteRecursively())
            assertFalse(root.exists())
        }
    }

    @Test fun unreadableFileIsPreservedUntilPermissionAndPendingUpdatesRecover() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val root = File(cache, "learning-memory-denied-${UUID.randomUUID()}")
        check(root.mkdir())
        val file = File(root, "personal.tsv")
        try {
            file.writeText("fixture.pkg\t合成旧词\t3.0\t1000\n")
            assumeTrue("fixture must be able to deny read permission", file.setReadable(false, false))
            assumeTrue("fixture uid must observe the denial", !file.canRead())
            val storage = LearningMemory.FileStorage(file)
            val memory = LearningMemory(storage, clock = { 2000 })
            memory.record("fixture.pkg", "合成新词", 2000)
            memory.flush()
            check(file.setReadable(true, true))
            assertEquals("fixture.pkg\t合成旧词\t3.0\t1000\n", file.readText())
            memory.flush()
            val reopened = LearningMemory(storage, clock = { 2000 })
            assertEquals(setOf("合成旧词", "合成新词"), reopened.rows().map { it.word }.toSet())
        } finally {
            file.setReadable(true, true)
            assertTrue(root.deleteRecursively())
            assertFalse(root.exists())
        }
    }
}
