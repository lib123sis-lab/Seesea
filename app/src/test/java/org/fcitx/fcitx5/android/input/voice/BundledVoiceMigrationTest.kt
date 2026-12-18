/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

class BundledVoiceMigrationTest {
    @get:Rule val temporary = TemporaryFolder()
    private val names = listOf("encoder", "decoder", "joiner", "tokens")

    private fun previous(): File = temporary.newFolder().also { dir ->
        names.forEach { File(dir, it).writeText(it) }
    }

    private fun open(dir: File, load: () -> String) = BundledVoiceMigration.open(
        dir, names,
        verified = { names.all { File(dir, it).let { file -> file.isFile && file.readText() == it } } },
        fromApk = load, fromDisk = { "disk" }
    )

    @Test fun newInstallNeverExtractsPrivateFiles() {
        val dir = File(temporary.root, "missing")
        assertEquals("apk", open(dir) { "apk" })
        assertFalse(dir.exists())
    }

    @Test fun successfulUpgradeRemovesOnlyKnownDuplicates() {
        val dir = previous()
        val unrelated = File(dir, "custom").apply { writeText("keep") }
        assertEquals("apk", open(dir) { "apk" })
        assertEquals("keep", unrelated.readText())
        assertTrue(names.none { File(dir, it).exists() })
        val clean = previous()
        assertEquals("apk", open(clean) { "apk" })
        assertFalse(clean.exists())
    }

    @Test fun missingAssetOrUnsupportedJniKeepsPreviousModel() {
        val dir = previous()
        assertEquals("disk", open(dir) { throw IOException() })
        assertEquals("disk", open(dir) { throw UnsatisfiedLinkError() })
        assertEquals("disk", open(dir) { throw IllegalArgumentException() })
        assertTrue(names.all { File(dir, it).readText() == it })
    }

    @Test fun modifiedCopiesAreNeitherDeletedNorUsed() {
        val dir = previous()
        File(dir, "encoder").writeText("changed")
        assertEquals("apk", open(dir) { "apk" })
        assertThrows(IOException::class.java) { open(dir) { throw IOException() } }
        assertEquals("changed", File(dir, "encoder").readText())
        assertTrue(names.all { File(dir, it).exists() })
    }

    @Test fun cancellationDoesNotLoadOrDeletePreviousCopy() {
        val dir = previous()
        assertThrows(CancellationException::class.java) { open(dir) { throw CancellationException() } }
        assertTrue(names.all { File(dir, it).exists() })
    }
}
