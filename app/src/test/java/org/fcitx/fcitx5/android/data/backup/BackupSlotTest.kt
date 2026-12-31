// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupSlotTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun fixedNameIsNeverAParentOrALegacyPruneTarget() {
        assertEquals("Seesea-user-data.zip", BackupSlot.FILE_NAME)
        assertFalse(BackupChain.automatic.matches(BackupSlot.FILE_NAME))
    }

    @Test fun distinguishProviderSuffixFromUnrelatedFiles() {
        assertTrue(BackupSlot.numberedCopy("Seesea-user-data (1).zip"))
        assertTrue(BackupSlot.numberedCopy("Seesea-user-data(23).zip"))
        assertFalse(BackupSlot.numberedCopy("Seesea-user-data.zip"))
        assertFalse(BackupSlot.numberedCopy("Seesea-user-data (notes).zip"))
        assertFalse(BackupSlot.numberedCopy("other (2).zip"))
        assertFalse(BackupSlot.numberedCopy(null))
    }

    private fun replace(dest: File, writer: (File) -> Unit) {
        val next = files.newFile().apply { writeText("full") }
        BackupSlot.replace(files.root, next, { dest.inputStream() }, { it.readText() == "previous" }, writer)
        assertTrue(files.root.listFiles()!!.none { it.name.startsWith("rollback-") })
    }

    @Test fun oneCompleteCopyReplacesTheLongerPreviousContents() {
        val dest = files.newFile(BackupSlot.FILE_NAME).apply { writeText("previous") }
        replace(dest) { it.copyTo(dest, overwrite = true) }
        assertEquals("full", dest.readText())
    }

    @Test fun writeFailureOrInvalidReadbackRestoresPreviousCopy() {
        for (throws in listOf(false, true)) {
            val dest = files.newFile().apply { writeText("previous") }
            val result = runCatching {
                replace(dest) {
                    if (it.readText() == "full") {
                        dest.writeText("bad")
                        if (throws) throw IOException("disk full")
                    } else it.copyTo(dest, overwrite = true)
                }
            }
            assertTrue(result.exceptionOrNull() is IOException || result.exceptionOrNull() is IllegalStateException)
            assertEquals("previous", dest.readText())
        }
    }

    @Test fun unrelatedDocumentWithSameNameIsNeverTruncated() {
        val dest = files.newFile(BackupSlot.FILE_NAME).apply { writeText("unrelated") }
        var called = false
        val result = runCatching { replace(dest) { called = true } }
        assertTrue(result.isFailure)
        assertFalse(called)
        assertEquals("unrelated", dest.readText())
    }
}
