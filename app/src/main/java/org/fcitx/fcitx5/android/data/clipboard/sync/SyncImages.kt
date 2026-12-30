/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard.sync
import org.fcitx.fcitx5.android.data.clipboard.ClipboardGuard
import org.fcitx.fcitx5.android.data.clipboard.ClipboardPayloadType
import android.content.ClipData
import org.fcitx.fcitx5.android.data.clipboard.ClipboardBatch
import org.fcitx.fcitx5.android.data.clipboard.PinnedImageAssets
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File

object SyncImages {
    private val deadlines=java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
    data class Cached(val file: File, val uri: Uri, val mime: String)
    internal fun items(clip: ClipData) = List(clip.itemCount) { index ->
        val item = clip.getItemAt(index)
        ClipboardBatch.Item(item.text?.toString(), item.uri?.takeIf {
            it.scheme == "content" && !it.authority.isNullOrBlank()
        })
    }

    /** No provider access on the main thread or while holding the history/database lock. */
    internal suspend fun <R> withStaged(
        context: Context,
        clip: ClipData,
        items: List<ClipboardBatch.Item<Uri>>,
        limit: Int = ClipboardBatch.IMAGE_LIMIT,
        allowed: () -> Boolean,
        block: suspend (List<ClipboardBatch.Part>, Map<String, Staged>) -> R
    ): R {
        val images = linkedMapOf<String, Staged>()
        val fallback = clip.description.hasMimeType("image/*")
        val deadline = android.os.SystemClock.elapsedRealtime() + 60_000L
        fun reading() = allowed() && android.os.SystemClock.elapsedRealtime() < deadline
        try {
            val parts = ClipboardBatch.parts(items, limit) { uri ->
                if (!reading()) return@parts null
                val staged = try {
                    val body = readImage(context, uri, fallback, ::reading) ?: return@parts null
                    if (!reading()) return@parts null
                    stage(context, body)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A revoked URI or malformed image must not discard the rest of the copy.
                    return@parts null
                }
                if (staged.key in images) discard(staged) else images[staged.key] = staged
                staged.key
            }
            return block(parts, images)
        } finally {
            images.values.forEach(::discard)
        }
    }

    private fun readImage(context: Context, uri: Uri, fallback: Boolean, allowed: () -> Boolean): ByteArray? {
        val mime = context.contentResolver.getType(uri)
        if (!(mime?.startsWith("image/") ?: fallback) || !allowed()) return null
        val bytes=context.contentResolver.openInputStream(uri)?.use { stream ->
            val timeout=deadlines.schedule({ try { stream.close() } catch (_: Exception) { } },60,java.util.concurrent.TimeUnit.SECONDS)
            try {
            val out=ByteArrayOutputStream(); val buffer=ByteArray(8192); var total=0
            val deadline=android.os.SystemClock.elapsedRealtime()+60000
            while (true) { check(allowed() && android.os.SystemClock.elapsedRealtime()<deadline); val n=stream.read(buffer); if(n<0) break; total+=n; require(total<=ImagePayload.MAX_DATA); out.write(buffer,0,n) }; out.toByteArray()
            } finally { timeout.cancel(false) }
        } ?: return null
        val format=when { bytes.size>8 && bytes[0]==0x89.toByte() && bytes[1]==80.toByte() -> ImagePayload.PNG
            bytes.size>2 && bytes[0]==0xff.toByte() && bytes[1]==0xd8.toByte() -> ImagePayload.JPEG; else -> 0 }
        if(format!=0) return ImagePayload.pack(format,bytes)
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }; BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        require(bounds.outWidth in 1..30000 && bounds.outHeight in 1..30000 && bounds.outWidth.toLong()*bounds.outHeight<=32000000)
        // Bound peak memory when a non-PNG/JPEG source needs a full-resolution transcode.
        val expected = bounds.outWidth.toLong() * bounds.outHeight * 4
        val runtime = Runtime.getRuntime()
        val free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
        require(expected + 3L * ImagePayload.MAX_DATA < free) { "图片过大，内存不足，请缩小后再试" }
        val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: error("不支持此图片格式")
        try { val out=object: ByteArrayOutputStream() { override fun write(b: ByteArray,off: Int,len: Int) { require(count.toLong()+len<=ImagePayload.MAX_DATA); super.write(b,off,len) }; override fun write(b: Int) { require(count<ImagePayload.MAX_DATA); super.write(b) } }; check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out)); return ImagePayload.pack(ImagePayload.PNG,out.toByteArray()) }
        finally { bitmap.recycle() }
    }
    internal fun validateImageBody(body: ByteArray) {
        val info=ImagePayload.inspect(body); val bytes=ImagePayload.data(body)
        val options=BitmapFactory.Options().apply {
            var sample=1
            while(info.width/sample>512 || info.height/sample>512)sample*=2
            inSampleSize=sample
        }
        val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,options) ?: error("无法解码图片")
        bitmap.recycle()
    }
    data class Staged(val file: File, val mime: String, val extension: String, val key: String)
    private fun stagingDirectory(context: Context) = File(context.cacheDir.canonicalFile,"clipboard-sync-staging")
    fun clearStages(context: Context) = SyncImageStaging.clear(stagingDirectory(context))
    fun stage(context: Context, body: ByteArray): Staged {
        val info=ImagePayload.inspect(body); validateImageBody(body)
        val bytes = ImagePayload.data(body)
        val key = PinnedImageAssets.nameOf(bytes, info)
        return Staged(SyncImageStaging.stage(stagingDirectory(context), bytes), info.mime, key.substringAfterLast('.'), key)
    }
    fun discard(image: Staged?) { image?.file?.delete() }
    private val cachedName = Regex("(?:image|history)-[0-9a-f-]{36}\\.(png|jpg)")
    private fun files(context: Context) = File(context.filesDir.canonicalFile, "clipboard-sync/images")
        .listFiles()?.filter { cachedName.matches(it.name) }?.sortedByDescending { it.lastModified() }.orEmpty()

    internal fun expireHistory(context: Context, cutoff: Long): Boolean {
        var changed = false
        for (file in files(context)) {
            if (file.name.startsWith("history-") && file.lastModified() < cutoff && file.delete()) changed = true
        }
        return changed
    }

    fun publish(context: Context, image: Staged, valid: () -> Boolean, historyTime: Long? = null): Cached? {
        val dir = File(context.filesDir.canonicalFile, "clipboard-sync/images")
        if (historyTime != null) {
            val duplicate = files(context).firstOrNull {
                it.length() == image.file.length() && runCatching { PinnedImageAssets.inspect(it).name }.getOrNull() == image.key
            }
            if (!valid()) return null
            if (duplicate != null) {
                if (duplicate.lastModified() < historyTime) check(duplicate.setLastModified(historyTime))
                return cached(context, duplicate)
            }
            check(image.file.setLastModified(historyTime))
        }
        val file = SyncImageStaging.publish(image.file, dir, image.extension, valid, historyTime != null) ?: return null
        files(context).drop(ClipboardBatch.IMAGE_LIMIT).forEach { it.delete() }
        return file.takeIf { it.isFile }?.let { cached(context, it) }
    }
    private fun cached(context: Context, file: File) = Cached(
        file, FileProvider.getUriForFile(context, context.packageName + ".clipboard-sync.images", file),
        if (file.extension == "png") "image/png" else "image/jpeg"
    )
    fun list(context: Context): List<Cached> = files(context).map { cached(context, it) }
    fun latest(context: Context): Cached? = list(context).firstOrNull()
    fun copy(context: Context, image: Cached): Boolean = image.uri != Uri.EMPTY && runCatching {
        ClipboardGuard.trySetPrimaryClip(context, ClipData.newUri(context.contentResolver, "同步图片", image.uri))
    }.getOrDefault(false)
    fun apply(context: Context, type: Int, body: ByteArray) {
        if(type==ClipboardPayloadType.TEXT) ClipboardGuard.setPrimaryClip(context, ClipData.newPlainText("同步文本",String(body,Charsets.UTF_8)))
        else error("Images must be staged and published under the receive guard")
    }
}
