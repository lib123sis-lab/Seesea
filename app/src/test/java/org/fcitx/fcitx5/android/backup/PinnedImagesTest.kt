// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.data.clipboard.*
import org.fcitx.fcitx5.android.data.clipboard.db.PinnedImageEntry
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule
import java.io.File
import java.io.ByteArrayOutputStream

class PinnedImagesTest {
    @get:Rule val temp=TemporaryFolder()
    private fun png(): File=temp.newFile().also { it.writeBytes(java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAIAAAADCAIAAAA2iEnWAAAAC0lEQVR4nGNgwAIAABUAAapll8QAAAAASUVORK5CYII=")) }
    private fun entry(name: String="a".repeat(64)+".png", bytes: Long=100, stamp: Long=123)=PinnedImageEntry(name,"image/png",bytes,stamp)
    private class Store(val rows: MutableList<PinnedImageEntry> = mutableListOf()): PinnedImageRestore.Store {
        var fail=false
        override suspend fun <T> transaction(block: suspend () -> T): T {
            val before=rows.toList()
            try { return block() } catch(e: Exception) { rows.clear();rows.addAll(before);throw e }
        }
        override suspend fun all()=rows.toList()
        override suspend fun insert(entry: PinnedImageEntry) { rows.add(entry);if(fail) error("injected DB write failure") }
    }
    @Test fun mergePreservesExistingAndIsIdempotent()=runBlocking {
        val original=entry();val incoming=entry("b".repeat(64)+".png")
        val store=Store(mutableListOf(original));var publishes=0
        assertEquals(PinnedImageRestore.Result(1,1),PinnedImageRestore.merge(listOf(original.copy(timestamp=999),incoming),store){publishes++})
        assertEquals(original,store.rows.first())
        assertEquals(PinnedImageRestore.Result(0,2),PinnedImageRestore.merge(listOf(original,incoming),store){publishes++})
        assertEquals(2,store.rows.size);assertEquals(2,publishes)
    }
    @Test fun databaseFailureRollsBackIndexButMayLeaveOnlyUnindexedAssets()=runBlocking {
        val store=Store(mutableListOf(entry()));store.fail=true;var published=false
        try { PinnedImageRestore.merge(listOf(entry("b".repeat(64)+".png")),store){published=true};fail() }catch(_: IllegalStateException){}
        assertTrue(published);assertEquals(listOf(entry()),store.rows)
    }
    @Test fun assetPublishFailureCannotCommitIndex()=runBlocking {
        val store=Store(mutableListOf(entry()))
        try { PinnedImageRestore.merge(listOf(entry("b".repeat(64)+".png")),store){error("injected file failure")};fail() }catch(_: IllegalStateException){}
        assertEquals(listOf(entry()),store.rows)
    }
    @Test fun capacityAndConflictingExistingMetadataFailBeforePublishing()=runBlocking {
        val full=(0 until 100).map { entry(it.toString(16).padStart(64,'0')+".png") }
        val store=Store(full.toMutableList());var published=false
        try { PinnedImageRestore.merge(listOf(entry("f".repeat(64)+".png")),store){published=true};fail() }catch(_: IllegalArgumentException){}
        assertFalse(published);assertEquals(full,store.rows)
        val duplicate=Store(mutableListOf(entry()))
        try { PinnedImageRestore.merge(listOf(entry(bytes=101)),duplicate){published=true};fail() }catch(_: IllegalArgumentException){}
        assertFalse(published)
    }
    @Test fun invalidPathsMimeSizeAndDuplicateNamesRejected() {
        for(items in listOf(listOf(entry("../image.png")),listOf(entry().copy(mime="text/plain")),
            listOf(entry(bytes=0)),listOf(entry(),entry()),listOf(entry(stamp=-1)))) {
            assertThrows(IllegalArgumentException::class.java){PinnedImageRestore.validate(items)}
        }
        val big=(0..8).map { entry(it.toString().padStart(64,'0')+".png",16L*1024*1024) }
        assertThrows(IllegalArgumentException::class.java){PinnedImageRestore.validate(big)}
    }
    @Test fun realArchiveRoundTripPreservesOriginalImageBytes() {
        val source=png();val info=PinnedImageAssets.inspect(source)
        val external=temp.newFolder();val cache=temp.newFolder()
        val prepared=BackupExportPreparation.prepare(external,cache,BackupMetadata("org.test.keyboard","0.5.8",422,123),
            setOf(BackupModule.USER_CONTENT),{byteArrayOf()},{byteArrayOf()},pinnedImages={listOf(BackupSource(BackupRoot.PINNED_IMAGES,info.name,source))})
        prepared.use {
            val stage=temp.newFolder()
            java.util.zip.ZipInputStream(it.archive.inputStream()).use { zip -> org.fcitx.fcitx5.android.utils.SafeZipExtractor.extract(zip,stage) }
            val inspected=BackupArchive.inspect(stage,"org.test.keyboard")
            val files=BackupPinnedImages.files(inspected)
            assertEquals(1,files.size);assertArrayEquals(source.readBytes(),files.single().readBytes())
        }
    }
    @Test fun changedStagedImageIsRejectedAgainBeforeRestore() {
        val file=png();val info=PinnedImageAssets.inspect(file)
        val backup=InspectedBackup(BackupManifest(1,BackupMetadata("org.test.keyboard","0.5.8",422,1),listOf(BackupModule.USER_CONTENT),
            listOf(BackupEntry(BackupRoot.PINNED_IMAGES,info.name,info.bytes,info.name.substringBefore('.')))),
            mapOf("entries/pinned-images/${info.name}" to file))
        assertEquals(listOf(file),BackupPinnedImages.files(backup))
        file.writeBytes(byteArrayOf(1,2,3))
        assertThrows(IllegalArgumentException::class.java){BackupPinnedImages.files(backup)}
    }
    @Test fun unselectedPersonalModuleNeverReadsImages() {
        BackupExportPreparation.prepare(temp.newFolder(),temp.newFolder(),BackupMetadata("org.test.keyboard","0.5.8",422,1),
            setOf(BackupModule.RESOURCES),{error("settings read")},{"{}".toByteArray()},
            pinnedImages={error("images read without user-content selection")}).use { prepared ->
            assertTrue(prepared.manifest.entries.none { it.root==BackupRoot.PINNED_IMAGES })
        }
    }
    @Test fun validDigestCannotDisguiseNonImageBytes() {
        val data="not an image".toByteArray();val file=temp.newFile().also { it.writeBytes(data) }
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
        val name="$hash.png"
        val backup=InspectedBackup(BackupManifest(1,BackupMetadata("org.test.keyboard","0.5.8",422,1),listOf(BackupModule.USER_CONTENT),
            listOf(BackupEntry(BackupRoot.PINNED_IMAGES,name,data.size.toLong(),hash))), mapOf("entries/pinned-images/$name" to file))
        assertThrows(IllegalArgumentException::class.java){BackupPinnedImages.files(backup)}
    }
}
