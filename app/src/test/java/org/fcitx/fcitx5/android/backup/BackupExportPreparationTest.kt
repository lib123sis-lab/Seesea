// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.utils.SafeZipExtractor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipInputStream

class BackupExportPreparationTest {
    @Test fun legacyStyleExportMatchesLiveValuesWithoutChangingStore() {
        val styles = mapOf("opacity:Saturn" to 20, "brightness:Saturn" to 120,
            "brightness:Moon" to 151, "brightness:Sun" to -1, "opacity:Sun" to 150,
            "celestialMotion:Saturn" to 1, "photoMotion:Saturn" to 3)
        assertEquals(mapOf("opacity:Saturn" to 20, "brightness:Saturn" to 120,
            "brightness:Moon" to 150, "brightness:Sun" to 0, "opacity:Sun" to 100,
            "celestialMotion:Saturn" to 1, "photoMotion:Saturn" to 0), PortableAppearance.exportStyles(styles))
        assertEquals(20, styles["opacity:Saturn"])
        assertEquals(151, styles["brightness:Moon"])
    }

    @Test fun legacyPositionsAreNormalizedOnlyForExport() {
        val raw = """{"entries":[{"word":"测试","code":"","position":2,"weight":10}]}"""
        assertTrue(runCatching { PortableDictionary.validate(raw) }.isFailure)
        val normalized = requireNotNull(PortableDictionary.export(raw)).decodeToString()
        assertTrue(PortableDictionary.validate(normalized))
        assertTrue("测试" in normalized)
    }

    @org.junit.Before fun installContract() {
        org.fcitx.fcitx5.android.input.learning.CorrectionLearningBootstrap.install()
    }

    @Test fun portableLearningIsPersonalOnlyAndRoundTripsWithoutNativeFingerprint() {
        val payload = org.fcitx.fcitx5.android.data.learning.CorrectionLearning().toState(System.currentTimeMillis(), 1000)
        val prepared = BackupExportPreparation.prepare(temp.newFolder(), temp.newFolder(), metadata,
            setOf(BackupModule.USER_CONTENT), { error("settings") }, { error("resources") }, learningState = { payload })
        prepared.use {
            val backup = inspect(it.archive)
            assertArrayEquals(payload, BackupLearningState.readPayload(backup).bytes)
            assertEquals(listOf(BackupRoot.LEARNING_STATE), backup.manifest.entries.map { entry -> entry.root })
            assertEquals(setOf("archive.zip"), it.archive.parentFile!!.list()!!.toSet())
        }
        BackupExportPreparation.prepare(temp.newFolder(), temp.newFolder(), metadata,
            setOf(BackupModule.SETTINGS), { "{}".toByteArray() }, { error("resources") },
            learningState = { error("unselected private data read") }).close()
    }
    @Test fun corruptLearningExportFailsAndCleansStaging() {
        val cache = temp.newFolder()
        assertThrows(Exception::class.java) {
            BackupExportPreparation.prepare(temp.newFolder(), cache, metadata, setOf(BackupModule.USER_CONTENT),
                { error("settings") }, { error("resources") }, learningState = { byteArrayOf(1,2,3) })
        }
        assertTrue(cache.list()!!.isEmpty())
    }
    @get:Rule val temp = TemporaryFolder()
    private val metadata = BackupMetadata("org.example.ime", "test", 382, 1000)
    private fun inspect(file: File): InspectedBackup {
        val stage = temp.newFolder()
        ZipInputStream(file.inputStream()).use { SafeZipExtractor.extract(it, stage) }
        return BackupArchive.inspect(stage, metadata.applicationId)
    }
    @Test fun selectedModulesGenerateRealStandaloneZipBeforeDestinationPicker() {
        val external = temp.newFolder(); val cache = temp.newFolder()
        File(external, "data/pinyin").mkdirs(); File(external, "data/pinyin/customphrase").writeText("kbky,1=可不可以")
        val prepared = BackupExportPreparation.prepare(external, cache, metadata, BackupModule.entries.toSet(),
            { "{\"synthetic\":\"preferences\"}".toByteArray() }, { "{\"synthetic\":\"inventory\"}".toByteArray() })
        val result = inspect(prepared.archive)
        assertEquals(prepared.manifest, result.manifest)
        assertEquals(3, result.files.size)
        assertEquals("kbky,1=可不可以", result.files.getValue("entries/pinyin-user/customphrase").readText())
        assertEquals(setOf("archive.zip"), prepared.archive.parentFile!!.list()!!.toSet())
        prepared.close()
        assertTrue(cache.list()!!.isEmpty())
        assertTrue(File(external, "data/pinyin/customphrase").isFile)
    }
    @Test fun unselectedAdaptersAreNotCalled() {
        val prepared = BackupExportPreparation.prepare(temp.newFolder(), temp.newFolder(), metadata,
            setOf(BackupModule.USER_CONTENT), { error("settings read unexpectedly") }, { error("inventory read unexpectedly") })
        assertTrue(inspect(prepared.archive).manifest.entries.isEmpty())
        prepared.close(); prepared.close()
    }
    @Test fun personalBackupPreservesLearningAndImportsWithoutThemesOrDownloadablePacks() {
        val external = temp.newFolder()
        fun put(path: String) = File(external, path).apply { parentFile!!.mkdirs(); writeText("synthetic") }
        listOf("data/pinyin/user.dict", "data/pinyin/user.history", "data/pinyin/customphrase",
            "data/pinyin/dictionaries/个人.dict", "data/pinyin/dictionaries/个人停用.dict.disable",
            "data/pinyin/dictionaries/optional-game-roco.dict",
            "data/pinyin/dictionaries/optional-download-zhwiki.dict",
            "theme/character.json", "theme/character-src", "theme/character-cropped.png").forEach(::put)
        val prepared = BackupExportPreparation.prepare(external, temp.newFolder(), metadata,
            setOf(BackupModule.USER_CONTENT), { error("settings must not be read") }, { error("inventory must not be read") })
        try {
            val entries = inspect(prepared.archive).manifest.entries
            assertEquals(5, entries.size)
            assertEquals(setOf("user.dict", "user.history", "customphrase", "个人.dict", "个人停用.dict.disable"), entries.map { it.path }.toSet())
        } finally { prepared.close() }
    }
    @Test fun optionalSettingsExportDoesNotCopyThemeFiles() {
        val external = temp.newFolder()
        File(external, "theme").mkdirs()
        File(external, "theme/character.json").writeText("synthetic")
        val prepared = BackupExportPreparation.prepare(external, temp.newFolder(), metadata,
            setOf(BackupModule.SETTINGS), { "{}".toByteArray() }, { error("unexpected inventory") })
        try {
            val entries = inspect(prepared.archive).manifest.entries
            assertEquals(listOf(BackupRoot.PREFERENCES), entries.map { it.root })
            assertTrue(File(external, "theme/character.json").isFile)
        } finally { prepared.close() }
    }
    @Test fun personalDataAndSettingsPrepareTogetherWithoutResourceInventory() {
        val prepared = BackupExportPreparation.prepare(temp.newFolder(), temp.newFolder(), metadata,
            setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS), { "{}".toByteArray() }, { error("resources are not required") })
        try {
            val backup = inspect(prepared.archive)
            assertEquals(listOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS), backup.manifest.modules)
            assertEquals(listOf(BackupRoot.PREFERENCES), backup.manifest.entries.map { it.root })
        } finally { prepared.close() }
    }
    @Test fun pinsHaveRealPayloadAndHashAndStagingIsCleaned() {
        val cache = temp.newFolder()
        val bytes = BackupPinnedClipboard.encode(listOf(
            BackupPinnedClipboard.Item("合成钉住文本", true, false, 123, "text/plain", true)))
        val prepared = BackupExportPreparation.prepare(temp.newFolder(), cache, metadata,
            setOf(BackupModule.USER_CONTENT), { error("unexpected") }, { error("unexpected") },
            pinnedClipboard = { bytes })
        val inspected = inspect(prepared.archive)
        val file = inspected.files.getValue("entries/pinned-clipboard/pinned.json")
        assertArrayEquals(bytes, file.readBytes())
        assertArrayEquals(bytes, BackupPinnedClipboard.readPayload(inspected))
        assertEquals("合成钉住文本", BackupPinnedClipboard.decode(file.readBytes()).single().text)
        assertEquals(listOf(BackupRoot.PINNED_CLIPBOARD), inspected.manifest.entries.map { it.root })
        assertEquals(setOf("archive.zip"), prepared.archive.parentFile!!.list()!!.toSet())
        prepared.close()
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun pinnedRestorePayloadRejectsChangedBytesAfterInspection() {
        val bytes = BackupPinnedClipboard.encode(listOf(
            BackupPinnedClipboard.Item("synthetic", true, false, 1, "text/plain", false)))
        val prepared = BackupExportPreparation.prepare(temp.newFolder(), temp.newFolder(), metadata,
            setOf(BackupModule.USER_CONTENT), { error("unexpected") }, { error("unexpected") },
            pinnedClipboard = { bytes })
        try {
            val inspected = inspect(prepared.archive)
            inspected.files.getValue("entries/pinned-clipboard/pinned.json").writeBytes(bytes + ' '.code.toByte())
            try { BackupPinnedClipboard.readPayload(inspected); fail("changed payload must fail") }
            catch (_: IllegalArgumentException) { }
        } finally { prepared.close() }
    }
    @Test fun settingsOnlyDoNotReadPinsAndMalformedPinsFailWithoutLeavingCache() {
        val prepared = BackupExportPreparation.prepare(temp.newFolder(), temp.newFolder(), metadata,
            setOf(BackupModule.SETTINGS), { "{}".toByteArray() }, { error("unexpected") },
            pinnedClipboard = { error("must not read clipboard") })
        prepared.close()
        val cache = temp.newFolder()
        try {
            BackupExportPreparation.prepare(temp.newFolder(), cache, metadata,
                setOf(BackupModule.USER_CONTENT), { error("unexpected") }, { error("unexpected") },
                pinnedClipboard = { "{}".toByteArray() })
            fail("invalid pins must fail")
        } catch (_: IllegalArgumentException) { }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun adapterFailureLeavesOriginalAndUnrelatedCacheUntouched() {
        val external = temp.newFolder(); val cache = temp.newFolder()
        val keep = File(cache, "unrelated").apply { writeText("keep") }
        try {
            BackupExportPreparation.prepare(external, cache, metadata, setOf(BackupModule.SETTINGS),
                { throw IllegalStateException("synthetic read failure") }, { error("unexpected") })
            fail("expected failure")
        } catch (e: IllegalStateException) { assertEquals("synthetic read failure", e.message) }
        assertEquals(listOf("unrelated"), cache.list()!!.toList())
        assertEquals("keep", keep.readText())
    }
    @Test fun twoPendingPreparationsUseDifferentOwnedDirectories() {
        val cache = temp.newFolder(); val external = temp.newFolder()
        val a = BackupExportPreparation.prepare(external, cache, metadata, setOf(BackupModule.RESOURCES), { error("unexpected") }, { "{}".toByteArray() })
        val b = BackupExportPreparation.prepare(external, cache, metadata, setOf(BackupModule.RESOURCES), { error("unexpected") }, { "{}".toByteArray() })
        assertNotEquals(a.archive, b.archive)
        a.close(); assertTrue(b.archive.isFile); b.close()
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun invalidMetadataClosesOutputAndCleansOwnedArchive() {
        val cache = temp.newFolder()
        try {
            BackupExportPreparation.prepare(temp.newFolder(), cache, metadata.copy(applicationId = "invalid"),
                setOf(BackupModule.USER_CONTENT), { error("unexpected") }, { error("unexpected") })
            fail("expected metadata failure")
        } catch (_: IllegalArgumentException) { }
        assertTrue("Failed preparation must not leave an open archive file", cache.list()!!.isEmpty())
    }
    @Test fun cancellationAfterArchiveCreationCleansOnlyOwnCache() {
        val cache = temp.newFolder()
        val keep = File(cache, "unrelated").apply { writeText("keep") }
        var checks = 0
        try {
            BackupExportPreparation.prepare(temp.newFolder(), cache, metadata, setOf(BackupModule.RESOURCES),
                { error("unexpected") }, { "{}".toByteArray() }, {
                    if (++checks == 3) throw java.util.concurrent.CancellationException("synthetic cancellation")
                })
            fail("expected cancellation")
        } catch (_: java.util.concurrent.CancellationException) { }
        assertEquals(3, checks)
        assertEquals(listOf("unrelated"), cache.list()!!.toList())
        assertEquals("keep", keep.readText())
    }
    @Test fun pendingArchiveResolvesOnlyOwnedTokenAndCanBeDiscardedAfterRecreation() {
        val cache = temp.newFolder()
        val prepared = BackupExportPreparation.prepare(temp.newFolder(), cache, metadata,
            setOf(BackupModule.USER_CONTENT), { error("unexpected") }, { error("unexpected") })
        val token = prepared.archive.parentFile!!.name
        assertEquals(prepared.archive, BackupExportPreparation.pendingArchive(cache, token))
        for (bad in listOf("../outside", token + "/archive.zip", "/absolute", "other")) {
            try { BackupExportPreparation.pendingArchive(cache, bad); fail("expected token rejection") }
            catch (_: IllegalArgumentException) { }
            try { BackupExportPreparation.discard(cache, bad); fail("expected token rejection") }
            catch (_: IllegalArgumentException) { }
        }
        assertTrue(prepared.archive.isFile)
        BackupExportPreparation.discard(cache, token)
        BackupExportPreparation.discard(cache, token)
        assertTrue(cache.list()!!.isEmpty())
    }

    @Test fun cancellationInterruptsPayloadWritingBeforeCompletingLargeArchive() {
        val external = temp.newFolder(); val cache = temp.newFolder()
        val keep = File(cache, "unrelated").apply { writeText("keep") }
        val original = ByteArray(1024 * 1024).also { java.util.Random(123L).nextBytes(it) }
        val source = File(external, "data/pinyin/user.dict").apply { parentFile.mkdirs(); writeBytes(original) }
        var observedBytes = 0L
        try {
            BackupExportPreparation.prepare(external, cache, metadata, setOf(BackupModule.USER_CONTENT),
                { error("unexpected") }, { error("unexpected") }, {
                    val directory = cache.listFiles()!!.singleOrNull { it.isDirectory }
                    val written = directory?.let { File(it, "archive.zip").length() } ?: 0L
                    if (written > 0) {
                        observedBytes = written
                        throw java.util.concurrent.CancellationException("cancel during payload")
                    }
                })
            fail("expected cancellation")
        } catch (_: java.util.concurrent.CancellationException) { }
        assertTrue("Cancellation must happen before the full incompressible payload is written: $observedBytes",
            observedBytes in 1 until original.size.toLong())
        assertEquals(listOf("unrelated"), cache.list()!!.toList())
        assertEquals("keep", keep.readText())
        assertArrayEquals(original, source.readBytes())
    }
}
