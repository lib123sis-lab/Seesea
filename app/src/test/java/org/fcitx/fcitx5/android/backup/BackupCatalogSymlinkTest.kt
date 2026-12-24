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
    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    @get:Rule val temp = TemporaryFolder()
    private fun rejects(block: () -> Unit) { try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) {} }
    @Test fun appearanceUsesResolvedAppRoot() {
        val root = temp.newFolder()
        val sources = BackupAppearanceFiles(File(root, "."))
        assertNull(sources.background())
        val image = File(root, PortableAppearance.BACKGROUND).apply { writeText("fixture") }
        assertEquals(image.canonicalFile, sources.background())
        val legacy = File(root, "appearance-font").apply { writeText("font") }
        assertEquals(legacy.canonicalFile, sources.font(legacy.name))
        val font = File(root, "appearance-fonts/" + "a".repeat(64))
        check(font.parentFile!!.mkdirs())
        font.writeText("fixture")
        assertEquals(font.canonicalFile, sources.font(font.name))
        rejects { sources.font("../appearance-font") }
        check(image.delete() && image.mkdir())
        rejects { sources.background() }
    }

    @Test fun appearanceAcceptsRootAliasButRejectsLinkedImageAndFontDirectory() {
        assumeFalse(isWindows)
        val root = temp.newFolder()
        val alias = Files.createSymbolicLink(temp.root.toPath().resolve("alias"), root.toPath())
        val image = File(root, PortableAppearance.BACKGROUND).apply { writeText("fixture") }
        assertNotEquals(image.canonicalFile, File(alias.toFile(), image.name).absoluteFile)
        val sources = BackupAppearanceFiles(alias.toFile())
        assertEquals(image.canonicalFile, sources.background())
        val outside = temp.newFolder()
        val font = File(outside, "a".repeat(64)).apply { writeText("font") }
        Files.delete(image.toPath())
        Files.createSymbolicLink(image.toPath(), font.toPath())
        Files.createSymbolicLink(root.toPath().resolve("appearance-fonts"), outside.toPath())
        rejects { sources.background() }
        rejects { sources.font(font.name) }
    }

    @Test fun linkedParentIsRejectedEvenWhenSelectedLeafDoesNotExist() {
        assumeFalse("Requires Linux symlink support; Windows privilege not requested", isWindows)
        val external = temp.newFolder(); val outside = temp.newFolder()
        Files.createSymbolicLink(File(external, "data").toPath(), outside.toPath())
        rejects { BackupDataCatalog(external).sources(setOf(BackupModule.USER_CONTENT)) }
        rejects { BackupResourceInventory.encode(external, "{\"files\":{}}".toByteArray(), emptyList()) }
        assertTrue(outside.list()!!.isEmpty())
    }
    @Test fun linkedPersonalFileCannotReadOutsideData() {
        assumeFalse("Requires Linux symlink support; Windows privilege not requested", isWindows)
        val external = temp.newFolder(); val outside = temp.newFile().apply { writeText("synthetic private contents") }
        val directory = File(external, "data/pinyin").apply { mkdirs() }
        Files.createSymbolicLink(File(directory, "user.dict").toPath(), outside.toPath())
        rejects { BackupDataCatalog(external).sources(setOf(BackupModule.USER_CONTENT)) }
        assertEquals("synthetic private contents", outside.readText())
    }
}
