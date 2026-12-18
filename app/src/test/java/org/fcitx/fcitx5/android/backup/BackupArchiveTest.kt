// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.utils.SafeZipExtractor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipInputStream

class BackupArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val metadata = BackupMetadata("org.example.ime", "0.5.8", 382, 1000)
    private fun source(root: BackupRoot = BackupRoot.PINYIN_USER, path: String = "customphrase", text: String = "kbky 可不可以") =
        BackupSource(root, path, File(temp.newFolder(), "source").apply { writeText(text) })
    private fun staged(modules: Set<BackupModule> = setOf(BackupModule.USER_CONTENT), sources: List<BackupSource> = listOf(source())): Pair<File, BackupManifest> {
        val bytes = ByteArrayOutputStream()
        val manifest = BackupArchive.write(bytes, metadata, modules, sources)
        val dir = temp.newFolder()
        ZipInputStream(ByteArrayInputStream(bytes.toByteArray())).use { SafeZipExtractor.extract(it, dir) }
        return dir to manifest
    }
    private fun reject(block: () -> Unit) {
        try { block(); fail("Invalid backup accepted") } catch (expected: Exception) { assertFalse(expected.message.isNullOrBlank()) }
    }
    private fun manifest(dir: File, value: BackupManifest) = File(dir, "manifest.json").writeText(Json.encodeToString(value))

    @Test fun selectedContentRoundTripsUnicodeWithActualDigests() {
        val (dir, written) = staged(sources = listOf(source(), source(BackupRoot.USER_DICTIONARIES, "个人.dict", "你好")))
        val inspected = BackupArchive.inspect(dir, metadata.applicationId)
        assertEquals(written, inspected.manifest)
        assertEquals(setOf(BackupModule.USER_CONTENT), inspected.manifest.modules.toSet())
        assertEquals(2, inspected.files.size)
        assertEquals("你好", inspected.files.getValue("entries/user-dictionaries/个人.dict").readText())
        assertTrue(written.entries.all { it.sha256.matches(Regex("[a-f0-9]{64}")) })
    }
    @Test fun englishPersonalDataRoundTripsAndRejectsOtherPaths() {
        val (dir, _) = staged(sources = listOf(source(BackupRoot.ENGLISH_USER, "hidden-words.txt", "example\n")))
        val inspected = BackupArchive.inspect(dir, metadata.applicationId)
        assertEquals("example\n", inspected.files.getValue("entries/english-user/hidden-words.txt").readText())
        reject { staged(sources = listOf(source(BackupRoot.ENGLISH_USER, "other.txt"))) }
    }
    @Test fun resourcesRemainAnIndependentModule() {
        val (dir, _) = staged(setOf(BackupModule.RESOURCES), listOf(source(BackupRoot.RESOURCE_INVENTORY, "inventory.json", "[]")))
        val result = BackupArchive.inspect(dir, metadata.applicationId)
        assertEquals(listOf(BackupModule.RESOURCES), result.manifest.modules)
        assertEquals(1, result.files.size)
    }
    @Test fun sourcesOutsideChosenModulesAreRejected() {
        reject { staged(setOf(BackupModule.USER_CONTENT), listOf(source(BackupRoot.PREFERENCES, "values.json"))) }
        reject { staged(emptySet(), emptyList()) }
    }
    @Test fun exportRejectsUnsafeAndDuplicateRelativeNames() {
        for (name in listOf("../secret", "/absolute", "a/../b", "a\\b", "C:drive", "a//b", "a\nb"))
            reject { staged(setOf(BackupModule.SETTINGS), listOf(source(BackupRoot.CONFIG, name))) }
        reject { staged(sources = listOf(source(), source())) }
    }
    @Test fun wrongPackageAndFutureSchemaLeavePayloadUntouched() {
        val (dir, written) = staged()
        val payload = File(dir, "entries/pinyin-user/customphrase")
        val before = payload.readBytes()
        reject { BackupArchive.inspect(dir, "org.other.ime") }
        manifest(dir, written.copy(schemaVersion = 2))
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
        assertArrayEquals(before, payload.readBytes())
    }
    @Test fun changedAndMissingPayloadsAreRejected() {
        val (dir, _) = staged()
        val payload = File(dir, "entries/pinyin-user/customphrase")
        payload.writeBytes(payload.readBytes().also { it[0] = (it[0].toInt() xor 1).toByte() })
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
        assertTrue(payload.delete())
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
    }
    @Test fun unlistedPayloadAndUnknownRootAreRejected() {
        val (dir, _) = staged()
        File(dir, "unexpected-private-data").writeText("synthetic")
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
        File(dir, "unexpected-private-data").delete()
        val file = File(dir, "manifest.json")
        file.writeText(file.readText().replace("pinyin-user", "unknown-root"))
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
    }
    @Test fun duplicateManifestPathsAndInvalidHashAreRejected() {
        val (dir, written) = staged()
        manifest(dir, written.copy(entries = written.entries + written.entries[0]))
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
        manifest(dir, written.copy(entries = listOf(written.entries[0].copy(sha256 = "not-a-sha"))))
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
    }
    @Test fun absentMalformedAndOversizedManifestAreRejected() {
        val dir = temp.newFolder()
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
        File(dir, "manifest.json").writeText("{}")
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
        File(dir, "manifest.json").writeBytes(ByteArray(2 * 1024 * 1024 + 1))
        reject { BackupArchive.inspect(dir, metadata.applicationId) }
    }
    @Test fun failedOutputDoesNotModifySourceFiles() {
        val input = source()
        val original = input.file.readBytes()
        val failed = object : OutputStream() { override fun write(value: Int) { throw IOException("synthetic full disk") } }
        reject { BackupArchive.write(failed, metadata, setOf(BackupModule.USER_CONTENT), listOf(input)) }
        assertArrayEquals(original, input.file.readBytes())
    }
    @Test fun archiveBudgetIncludesManifestAndRejectsOverflow() {
        val limit = 1024L * 1024 * 1024
        assertEquals(limit, BackupArchive.checkedArchiveBytes(limit - 4, 4))
        reject { BackupArchive.checkedArchiveBytes(limit, 1) }
        reject { BackupArchive.checkedArchiveBytes(Long.MAX_VALUE, 1) }
        reject { BackupArchive.checkedArchiveBytes(-1, 1) }
    }
    @Test fun manyIndependentEntriesRemainDistinct() {
        val original = source(text = "")
        val sources = (0 until 1000).map { BackupSource(BackupRoot.USER_DICTIONARIES, "word-$it.dict", original.file) }
        val (dir, _) = staged(sources = sources)
        val result = BackupArchive.inspect(dir, metadata.applicationId)
        assertEquals(1000, result.files.size)
    }
}
