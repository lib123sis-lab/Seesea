// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class BackupCatalogSymlinkTest {
    @get:Rule val temp = TemporaryFolder()
    private fun rejects(block: () -> Unit) { try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) {} }
    @Test fun linkedParentIsRejectedEvenWhenSelectedLeafDoesNotExist() {
        assumeFalse("Requires Linux symlink support; Windows privilege not requested", System.getProperty("os.name", "").startsWith("Windows"))
        val external = temp.newFolder(); val outside = temp.newFolder()
        Files.createSymbolicLink(File(external, "data").toPath(), outside.toPath())
        rejects { BackupDataCatalog(external).sources(setOf(BackupModule.USER_CONTENT)) }
        rejects { BackupResourceInventory.encode(external, "{\"files\":{}}".toByteArray(), emptyList()) }
        assertTrue(outside.list()!!.isEmpty())
    }
    @Test fun linkedPersonalFileCannotReadOutsideData() {
        assumeFalse("Requires Linux symlink support; Windows privilege not requested", System.getProperty("os.name", "").startsWith("Windows"))
        val external = temp.newFolder(); val outside = temp.newFile().apply { writeText("synthetic private contents") }
        val directory = File(external, "data/pinyin").apply { mkdirs() }
        Files.createSymbolicLink(File(directory, "user.dict").toPath(), outside.toPath())
        rejects { BackupDataCatalog(external).sources(setOf(BackupModule.USER_CONTENT)) }
        assertEquals("synthetic private contents", outside.readText())
    }
}
