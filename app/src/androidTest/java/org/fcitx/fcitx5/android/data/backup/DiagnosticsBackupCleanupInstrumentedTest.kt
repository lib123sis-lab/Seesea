/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.backup

import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

class DiagnosticsBackupCleanupInstrumentedTest {
    @Test
    fun cancelledExportDoesNotFollowReplacedDiagnosticFile() {
        val testCache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val root = File.createTempFile("diagnostics-cleanup-", ".test", testCache)
        assertTrue(root.delete() && root.mkdir())
        val external = File(root, "external").apply { check(mkdir()) }
        val cache = File(root, "cache").apply { check(mkdir()) }
        val target = File(external, "fixture.txt").apply { writeText("keep") }
        var link: File? = null
        try {
            var checkpoints = 0
            val cancelled = assertThrows(CancellationException::class.java) {
                BackupExportPreparation.prepare(
                    externalFiles = external,
                    cache = cache,
                    metadata = BackupMetadata("org.fcitx.fcitx5.android", "test", 1, 1),
                    modules = setOf(BackupModule.USER_CONTENT),
                    preferences = { error("not requested") },
                    inventory = { error("not requested") },
                    checkCancelled = {
                        if (++checkpoints == 2) {
                            val file = cache.listFiles()!!.single().listFiles()!!.single()
                            check(file.delete())
                            Os.symlink(target.absolutePath, file.absolutePath)
                            link = file
                            throw CancellationException("fixture")
                        }
                    },
                    diagnostics = { mapOf("diagnostic.txt" to "synthetic".toByteArray()) },
                )
            }
            assertTrue(cancelled.suppressed.any { it is IllegalArgumentException })
            assertEquals("keep", target.readText())
            assertEquals(target.absolutePath, Os.readlink(requireNotNull(link).absolutePath))
        } finally {
            link?.delete()
            root.deleteRecursively()
        }
    }
}
