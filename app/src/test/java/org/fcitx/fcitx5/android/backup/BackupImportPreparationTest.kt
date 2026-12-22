// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupImportPreparationTest {
    @get:Rule val temp = TemporaryFolder()
    private val metadata = BackupMetadata("org.example.ime", "test", 382, 1000)
    private fun legacyOptions() = BackupImportPreparation.LegacyOptions(
        setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS), mapOf("default" to setOf("haptic")))
    private fun legacyArchive(xml: String = """<map><boolean name="haptic" value="true"/></map>""", ambiguous: Boolean = false): ByteArray {
        val entries = linkedMapOf("metadata.json" to """{"packageName":"${metadata.applicationId}","versionCode":322,"versionName":"0.5.6","exportTime":1000}""",
            "external/data/pinyin/customphrase" to "kbky,1=可不可以",
            "shared_prefs/${metadata.applicationId}_preferences.xml" to xml,
            "databases/clbdb" to "synthetic-private-clipboard")
        if (ambiguous) entries["manifest.json"] = "{}"
        return ByteArrayOutputStream().also { output -> ZipOutputStream(output).use { zip ->
            for ((path, text) in entries) { zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
        } }.toByteArray()
    }
    private fun archive(): ByteArray {
        val source = temp.newFile().apply { writeText("kbky,1=可不可以") }
        return ByteArrayOutputStream().also {
            BackupArchive.write(it, metadata, setOf(BackupModule.USER_CONTENT),
                listOf(BackupSource(BackupRoot.PINYIN_USER, "customphrase", source)))
        }.toByteArray()
    }
    @Test fun reinspectionDetectsSameSizeContentEvenWithPreservedTimestamp() {
        BackupImportPreparation.prepare(archive().inputStream(), temp.newFolder(), metadata.applicationId).use { session ->
            val file = session.reinspect().files.values.single()
            val time = file.lastModified()
            file.writeBytes(ByteArray(file.length().toInt()))
            assertTrue(file.setLastModified(time))
            val failure = runCatching { session.reinspect() }.exceptionOrNull()
            assertEquals(BackupRestoreFailure.Kind.CORRUPT, BackupRestoreFailure.classify(requireNotNull(failure)))
        }
    }

    @Test fun autoExportDeduplicatesClocksButDetectsCalibrationChanges() {
        fun id(time: Long, factor: Int): String {
            val source = temp.newFile().apply { writeText("""{"exportedAt":$time,"calibrationFactor":$factor}""") }
            val file = temp.newFile()
            val manifest = file.outputStream().use {
                BackupArchive.write(it, metadata.copy(exportedAt = time), setOf(BackupModule.USER_CONTENT),
                    listOf(BackupSource(BackupRoot.USER_RANKING, "learning-meta.json", source)))
            }
            return AutoExportRunner.contentId(manifest, file)
        }
        assertEquals(id(1000, 1), id(2000, 1))
        assertNotEquals(id(1000, 1), id(2000, 2))
    }

    @Test fun validatesAndPreviewsInOwnedStagingWithoutChangingSource() {
        val cache = temp.newFolder(); val bytes = archive()
        val input = object : ByteArrayInputStream(bytes) {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        val prepared = BackupImportPreparation.prepare(input, cache, metadata.applicationId)
        assertTrue(input.closed)
        assertEquals(metadata, prepared.inspected.manifest.metadata)
        assertEquals(1, prepared.inspected.files.size)
        assertEquals("kbky,1=可不可以", prepared.inspected.files.values.single().readText())
        assertEquals(prepared.inspected.manifest, prepared.reinspect().manifest)
        prepared.close(); prepared.close()
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun rejectsWrongPackageAndClosesInputLeavingUnrelatedCache() {
        val cache = temp.newFolder(); File(cache, "keep").writeText("keep")
        val input = object : ByteArrayInputStream(archive()) {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        try { BackupImportPreparation.prepare(input, cache, "org.other.ime"); fail("wrong package") }
        catch (_: IllegalArgumentException) { }
        assertTrue(input.closed)
        assertEquals(listOf("keep"), cache.list()!!.toList())
        assertEquals("keep", File(cache, "keep").readText())
    }
    @Test fun cancellationDuringReadsClosesStreamAndRemovesPartialStaging() {
        val cache = temp.newFolder(); var checks = 0
        val input = object : ByteArrayInputStream(archive()) {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        try {
            BackupImportPreparation.prepare(input, cache, metadata.applicationId, checkCancelled = {
                if (++checks == 3) throw CancellationException("synthetic cancellation")
            })
            fail("expected cancellation")
        } catch (_: CancellationException) { }
        assertTrue(input.closed); assertEquals(3, checks)
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun rejectsTraversalBeforeAnyDestinationWrite() {
        val cache = temp.newFolder(); val outside = File(cache, "escape")
        val bytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("../escape")); zip.write(byteArrayOf(1)); zip.closeEntry()
            }
        }.toByteArray()
        try { BackupImportPreparation.prepare(ByteArrayInputStream(bytes), cache, metadata.applicationId); fail("traversal") }
        catch (_: IllegalArgumentException) { }
        assertFalse(outside.exists()); assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun reinspectionDetectsPayloadChangesAfterPreview() {
        val cache = temp.newFolder()
        val prepared = BackupImportPreparation.prepare(ByteArrayInputStream(archive()), cache, metadata.applicationId)
        prepared.inspected.files.values.single().writeText("tampered")
        try { prepared.reinspect(); fail("tampering") } catch (_: IllegalArgumentException) { }
        prepared.close(); assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun independentSessionsCannotRemoveEachOthersStaging() {
        val cache = temp.newFolder(); val bytes = archive()
        val first = BackupImportPreparation.prepare(ByteArrayInputStream(bytes), cache, metadata.applicationId)
        val second = BackupImportPreparation.prepare(ByteArrayInputStream(bytes), cache, metadata.applicationId)
        assertNotEquals(first.inspected.files.values.single(), second.inspected.files.values.single())
        first.close(); assertTrue(second.inspected.files.values.single().isFile)
        second.close(); assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun reinspectionRejectsAnOtherwiseValidChangedManifest() {
        val prepared = BackupImportPreparation.prepare(ByteArrayInputStream(archive()), temp.newFolder(), metadata.applicationId)
        val payload = prepared.inspected.files.values.single()
        val root = payload.parentFile!!.parentFile!!.parentFile!!
        val manifest = File(root, "manifest.json")
        val text = manifest.readText(); assertTrue(text.contains("382"))
        manifest.writeText(text.replace("382", "383"))
        try { prepared.reinspect(); fail("changed preview") } catch (_: IllegalArgumentException) { }
        prepared.close()
    }
    @Test fun missingCacheStillClosesTheProvidedStream() {
        val input = object : ByteArrayInputStream(byteArrayOf()) {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        try { BackupImportPreparation.prepare(input, File(temp.root, "missing"), metadata.applicationId); fail("missing cache") }
        catch (_: java.io.IOException) { }
        assertTrue(input.closed)
    }
    @Test fun providerCloseFailureCannotLeakSuccessfulStaging() {
        val cache = temp.newFolder()
        val input = object : ByteArrayInputStream(archive()) {
            override fun close() { throw java.io.IOException("synthetic provider close failure") }
        }
        try { BackupImportPreparation.prepare(input, cache, metadata.applicationId); fail("close failure") }
        catch (e: java.io.IOException) { assertEquals("synthetic provider close failure", e.message) }
        assertTrue("Failed provider close must not leak a prepared import", cache.list()!!.isEmpty())
    }
    @Test fun implicitParentNodesAreLimitedBeforeCreationAndAllStagingIsCleaned() {
        val cache = temp.newFolder()
        val bytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                for (path in listOf("a/b/c/file", "d/e/f/file")) {
                    zip.putNextEntry(ZipEntry(path)); zip.write(byteArrayOf(1)); zip.closeEntry()
                }
            }
        }.toByteArray()
        try { BackupImportPreparation.prepare(ByteArrayInputStream(bytes), cache, metadata.applicationId, nodeLimit = 8); fail("implicit nodes") }
        catch (e: IllegalArgumentException) { assertEquals("备份解压目录节点过多", e.message) }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun explicitlySelectedLegacyModulesUseTheVerifiedImportSession() {
        val cache = temp.newFolder()
        val prepared = BackupImportPreparation.prepare(ByteArrayInputStream(legacyArchive()), cache, metadata.applicationId, legacy = legacyOptions())
        assertTrue(prepared.convertedFromLegacy); assertTrue(prepared.warnings.isNotEmpty())
        assertEquals(322L, prepared.inspected.manifest.metadata.versionCode)
        assertEquals(setOf("entries/pinyin-user/customphrase", "entries/preferences/values.json"), prepared.inspected.files.keys)
        assertEquals(mapOf("default" to mapOf("haptic" to true)), BackupPreferenceValues.decode(
            prepared.inspected.files.getValue("entries/preferences/values.json").readBytes(), legacyOptions().allowedPreferences))
        assertEquals(prepared.inspected.manifest, prepared.reinspect().manifest)
        assertEquals(1, cache.list()!!.size)
        prepared.close(); assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun legacyConversionRequiresExplicitModuleAndKeyOptions() {
        val cache = temp.newFolder()
        try { BackupImportPreparation.prepare(ByteArrayInputStream(legacyArchive()), cache, metadata.applicationId); fail("implicit legacy conversion") }
        catch (_: IllegalArgumentException) { }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun simultaneousNewAndOldManifestsAreNotGuessed() {
        val cache = temp.newFolder()
        try { BackupImportPreparation.prepare(ByteArrayInputStream(legacyArchive(ambiguous = true)), cache, metadata.applicationId, legacy = legacyOptions()); fail("ambiguous format") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("同时包含")) }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun legacyFailureClosesProviderAndCleansConversionWithoutRemovingUnrelatedCache() {
        val cache = temp.newFolder(); File(cache, "keep").writeText("keep")
        val input = object : ByteArrayInputStream(legacyArchive("""<map><boolean name="haptic" value="bad"/></map>""")) {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        try { BackupImportPreparation.prepare(input, cache, metadata.applicationId, legacy = legacyOptions()); fail("bad legacy value") }
        catch (_: IllegalArgumentException) { }
        assertTrue(input.closed); assertEquals(listOf("keep"), cache.list()!!.toList())
    }
    @Test fun convertedPayloadSharesTheOriginalExtractionNodeBudget() {
        val cache = temp.newFolder()
        try { BackupImportPreparation.prepare(ByteArrayInputStream(legacyArchive()), cache, metadata.applicationId,
            nodeLimit = 12, legacy = legacyOptions()); fail("combined node budget") }
        catch (e: IllegalArgumentException) { assertEquals("备份解压目录节点过多", e.message) }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun providerCloseFailureAfterLegacyConversionCleansBothArchiveAndPayload() {
        val cache = temp.newFolder()
        val input = object : ByteArrayInputStream(legacyArchive()) {
            override fun close() { throw java.io.IOException("synthetic provider close failure") }
        }
        try { BackupImportPreparation.prepare(input, cache, metadata.applicationId, legacy = legacyOptions()); fail("provider close") }
        catch (e: java.io.IOException) { assertEquals("synthetic provider close failure", e.message) }
        assertTrue(cache.list()!!.isEmpty())
    }
}
