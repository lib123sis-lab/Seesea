// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupDataCatalogTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(root: File, name: String, text: String = name): File = File(root, name).apply {
        parentFile!!.mkdirs(); writeText(text)
    }
    private fun rejects(block: () -> Unit) {
        try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) { }
    }
    @Test fun personalContentIncludesLearningCustomPhrasesAndDisabledImportsOnly() {
        val root = temp.newFolder()
        val names = listOf("user.dict", "user.history", "customphrase")
        names.forEach { put(root, "data/pinyin/$it") }
        listOf("生活.dict", "学术.dict.disable", "optional-game-roco.dict", "optional-download-zhwiki.dict.disable", "download.sha256", "source.scel", "user.dict.transaction").forEach {
            put(root, "data/pinyin/dictionaries/$it")
        }
        put(root, "data/pinyin/diagnostics.txt")
        put(root, "data/english/hidden-words.txt", "example\n")
        put(root, "data/english/unrelated.txt", "exclude")
        put(root, "config/config")
        val result = BackupDataCatalog(root).sources(setOf(BackupModule.USER_CONTENT))
        assertEquals(names.toSet(), result.filter { it.root == BackupRoot.PINYIN_USER }.map { it.path }.toSet())
        assertEquals(setOf("生活.dict", "学术.dict.disable"), result.filter { it.root == BackupRoot.USER_DICTIONARIES }.map { it.path }.toSet())
        assertEquals(listOf("hidden-words.txt"), result.filter { it.root == BackupRoot.ENGLISH_USER }.map { it.path })
        assertTrue(result.all { it.root.module == BackupModule.USER_CONTENT })
    }
    @Test fun settingsDoNotIncludePersonalContentSecretsModelsOrArbitraryFiles() {
        val root = temp.newFolder()
        listOf("config/config", "config/profile", "config/conf/pinyin.conf", "data/pinyin/sp.dat", "data/pinyin/symbols",
            "theme/cat.json", "theme/cat-src", "theme/cat-cropped.png").forEach { put(root, it) }
        listOf("data/pinyin/user.dict", "config/secret.key", "config/conf/unknown.conf", "theme/secret.p12", "theme/nested/hidden.json",
            "databases/clbdb", "clipboard-sync/state.enc", "no_backup/legacy-bytes.enc", "models/voice.zip").forEach { put(root, it) }
        val result = BackupDataCatalog(root).sources(setOf(BackupModule.SETTINGS))
        assertEquals(8, result.size)
        assertTrue(result.all { it.root.module == BackupModule.SETTINGS })
        assertEquals(setOf("config", "profile", "conf/pinyin.conf"), result.filter { it.root == BackupRoot.CONFIG }.map { it.path }.toSet())
    }
    @Test fun resourcesDoNotCopyAnyModelPayloadOrUnknownDirectory() {
        val root = temp.newFolder()
        put(root, "models/model.onnx"); put(root, "data/pinyin/user.dict")
        assertTrue(BackupDataCatalog(root).sources(setOf(BackupModule.RESOURCES)).isEmpty())
        assertTrue(BackupDataCatalog(root).sources(emptySet()).isEmpty())
    }
    @Test fun missingDirectoriesAreNotCreatedOrModified() {
        val root = File(temp.root, "missing")
        assertTrue(BackupDataCatalog(root).sources(BackupModule.entries.toSet()).isEmpty())
        assertFalse(root.exists())
    }
    @Test fun unexpectedDirectoryInsteadOfPersonalFileFailsWithoutDeletingIt() {
        val root = temp.newFolder()
        put(root, "data/pinyin/user.dict/keep", "untouched")
        rejects { BackupDataCatalog(root).sources(setOf(BackupModule.USER_CONTENT)) }
        assertEquals("untouched", File(root, "data/pinyin/user.dict/keep").readText())
    }
    @Test fun deterministicOrderingAndActualArchiveRoundTrip() {
        val root = temp.newFolder()
        put(root, "data/pinyin/customphrase", "可不可以,kbky=1")
        put(root, "data/pinyin/dictionaries/z.dict", "dictionary-z")
        put(root, "data/pinyin/dictionaries/a.dict.disable", "dictionary-a")
        val catalog = BackupDataCatalog(root)
        val selected = setOf(BackupModule.USER_CONTENT)
        val sources = catalog.sources(selected)
        assertEquals(sources.map { it.path }, catalog.sources(selected).map { it.path })
        val zip = temp.newFile("out.zip")
        val written = BackupArchive.write(zip.outputStream(), BackupMetadata("org.example.ime", "test", 382, 0), selected, sources)
        val stage = temp.newFolder()
        java.util.zip.ZipInputStream(zip.inputStream()).use { org.fcitx.fcitx5.android.utils.SafeZipExtractor.extract(it, stage) }
        val inspected = BackupArchive.inspect(stage, "org.example.ime")
        assertEquals(written, inspected.manifest)
        assertEquals("可不可以,kbky=1", inspected.files.getValue("entries/pinyin-user/customphrase").readText())
    }
}
