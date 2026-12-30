// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.data.clipboard.db.*
import org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages
import org.fcitx.fcitx5.android.utils.appContext
import java.io.File

/** One in-process owner for the persistent index and immutable assets; never captures clipboard automatically. */
object PinnedImages {
    private val mutex=Mutex()
    private val database by lazy { Room.databaseBuilder(appContext, PinnedImageDatabase::class.java, "pinned-images.db").build() }
    private val store=object: PinnedImageRestore.Store {
        override suspend fun <T> transaction(block: suspend () -> T): T = database.withTransaction { block() }
        override suspend fun all()=database.images().all()
        override suspend fun insert(entry: PinnedImageEntry)=database.images().insert(entry)
    }
    private val sync=PinnedImageAssets.DirectorySync { directory ->
        val fd=Os.open(directory.absolutePath,OsConstants.O_RDONLY,0)
        try { Os.fsync(fd) } finally { Os.close(fd) }
    }
    private fun directory(context: Context): File = PinnedImageAssets.ensureDirectory(context.filesDir.canonicalFile,sync)
    private fun existingDirectory(context: Context): File = File(context.filesDir.canonicalFile,"clipboard-pinned/images").also {
        require(it.canonicalFile==it.absoluteFile && it.isDirectory) { "钉住图片目录不可用" }
    }
    fun validateImage(file: File) {
        val bytes=PinnedImageAssets.read(file)
        val format=if(bytes.isNotEmpty() && bytes[0]==0x89.toByte())
            org.fcitx.fcitx5.android.data.clipboard.sync.ImagePayload.PNG else org.fcitx.fcitx5.android.data.clipboard.sync.ImagePayload.JPEG
        org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.validateImageBody(
            org.fcitx.fcitx5.android.data.clipboard.sync.ImagePayload.pack(format,bytes))
    }
    private fun cached(context: Context, file: File, mime: String)=SyncImages.Cached(file,
        FileProvider.getUriForFile(context,context.packageName+".clipboard-sync.images",file),mime)

    suspend fun list(context: Context): List<SyncImages.Cached> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val items=store.all(); PinnedImageRestore.validate(items)
            if(items.isEmpty()) return@withLock emptyList()
            val dir=File(context.filesDir.canonicalFile,"clipboard-pinned/images")
            items.map { item ->
                val file=File(dir,item.name)
                if(PinnedImageAssets.available(file,item.bytes)) cached(context,file,item.mime)
                else SyncImages.Cached(file,android.net.Uri.EMPTY,item.mime) // Keep the unpin action available; never read an unsafe path.
            }
        }
    }
    private suspend fun cleanOrphans(dir: File) {
        val rows=store.all(); PinnedImageRestore.validate(rows)
        val active=rows.map { it.name }.toSet()
        val files=dir.listFiles() ?: error("无法读取钉住图片目录")
        require(files.size<=2048) { "钉住图片目录异常，请检查本地存储" }
        for(file in files) if(file.name !in active && (PinnedImageAssets.validName(file.name) ||
                file.name.matches(Regex("pending-[a-f0-9-]{36}\\.stage")))) {
            PinnedImageAssets.requirePlain(file)
            check(file.delete()) { "无法清理未提交图片" }
        }
    }
    private suspend fun merge(context: Context, files: List<File>, timestamp: Long, expectedNames: List<String>? = null): PinnedImageRestore.Result {
        files.forEach(::validateImage)
        val assets=files.map { PinnedImageAssets.inspect(it) }
        require(expectedNames==null || expectedNames==assets.map { it.name }) { "恢复暂存图片已变化" }
        val entries=assets.mapIndexed { index, item ->
            val time = if (expectedNames == null) ClipboardBatch.timestamp(timestamp, index) else timestamp
            PinnedImageEntry(item.name, item.mime, item.bytes, time)
        }
        val dir=directory(context); cleanOrphans(dir)
        return PinnedImageRestore.merge(entries,store) {
            files.zip(assets).forEach { (file,asset) -> PinnedImageAssets.publish(dir,file,asset.name,sync) }
        }
    }
    suspend fun pin(context: Context, image: SyncImages.Cached): PinnedImageRestore.Result =
        withContext(NonCancellable+Dispatchers.IO) { mutex.withLock { merge(context,listOf(image.file),System.currentTimeMillis()) } }

    suspend fun pinClipboard(context: Context, clip: android.content.ClipData): PinnedImageRestore.Result =
        withContext(NonCancellable+Dispatchers.IO) {
            SyncImages.withStaged(context, clip, SyncImages.items(clip), allowed = { true }) { _, images ->
                require(images.isNotEmpty()) { "剪贴板中没有图片" }
                mutex.withLock { merge(context, images.values.map { it.file }, System.currentTimeMillis()) }
            }
        }

    suspend fun unpin(context: Context, name: String) = withContext(NonCancellable+Dispatchers.IO) {
        require(PinnedImageAssets.validName(name))
        mutex.withLock {
            database.withTransaction { database.images().delete(name) }
            // Index commit is authoritative. Deferred object cleanup must not report a failed unpin.
            runCatching { cleanOrphans(directory(context)) }
        }
    }
    suspend fun restore(context: Context, backup: InspectedBackup): PinnedImageRestore.Result =
        withContext(NonCancellable+Dispatchers.IO) {
            mutex.withLock { merge(context,BackupPinnedImages.files(backup),backup.manifest.metadata.exportedAt,
                backup.manifest.entries.filter { it.root==BackupRoot.PINNED_IMAGES }.map { it.path }) }
        }

    suspend fun <T> withBackupSources(context: Context, enabled: Boolean, block: (List<BackupSource>) -> T): T =
        withContext(Dispatchers.IO) {
            if(!enabled) return@withContext block(emptyList())
            mutex.withLock {
                val items=store.all(); PinnedImageRestore.validate(items)
                if(items.isEmpty()) return@withLock block(emptyList())
                val dir=existingDirectory(context)
                val sources=items.map { item ->
                    val file=File(dir,item.name); validateImage(file); val actual=PinnedImageAssets.inspect(file)
                    require(actual.name==item.name && actual.bytes==item.bytes && actual.mime==item.mime) { "钉住图片校验失败" }
                    BackupSource(BackupRoot.PINNED_IMAGES,item.name,file)
                }
                block(sources) // Hold the same lock until the independent archive owns its bytes.
            }
        }
}
