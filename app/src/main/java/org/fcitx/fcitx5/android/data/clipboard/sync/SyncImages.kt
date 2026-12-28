/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard.sync
import org.fcitx.fcitx5.android.data.clipboard.ClipboardGuard
import org.fcitx.fcitx5.android.data.clipboard.ClipboardPayloadType
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object SyncImages {
    private val deadlines=java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
    data class Cached(val file: File, val uri: Uri, val mime: String)
    fun read(context: Context, clip: ClipData, allowed: () -> Boolean = { true }): Pair<Int,ByteArray>? {
        check(allowed())
        if (clip.itemCount==0) return null
        val item=clip.getItemAt(0)
        val uri=item.uri
        val mime = uri?.let { context.contentResolver.getType(it) }
        if (uri != null && (mime?.startsWith("image/") == true ||
                (mime == null && clip.description.hasMimeType("image/*")))) {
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
            if(format!=0) return ClipboardPayloadType.IMAGE to ImagePayload.pack(format,bytes).also { validateImageBody(it) }
            val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }; BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            require(bounds.outWidth in 1..30000 && bounds.outHeight in 1..30000 && bounds.outWidth.toLong()*bounds.outHeight<=32000000)
            // Bound peak memory when a non-PNG/JPEG source needs a full-resolution transcode.
            val expected = bounds.outWidth.toLong() * bounds.outHeight * 4
            val runtime = Runtime.getRuntime()
            val free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            require(expected + 3L * ImagePayload.MAX_DATA < free) { "图片过大，内存不足，请缩小后再试" }
            val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: error("不支持此图片格式")
            try { val out=object: ByteArrayOutputStream() { override fun write(b: ByteArray,off: Int,len: Int) { require(count.toLong()+len<=ImagePayload.MAX_DATA); super.write(b,off,len) }; override fun write(b: Int) { require(count<ImagePayload.MAX_DATA); super.write(b) } }; check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out)); return ClipboardPayloadType.IMAGE to ImagePayload.pack(ImagePayload.PNG,out.toByteArray()) }
            finally { bitmap.recycle() }
        }
        val text=item.text ?: return null // No content or ClipDescription sensitivity filtering.
        val bytes=text.toString().toByteArray(Charsets.UTF_8); require(bytes.size<=65536); return ClipboardPayloadType.TEXT to bytes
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
    data class Staged(val file: File, val mime: String, val extension: String)
    private fun stagingDirectory(context: Context) = File(context.cacheDir.canonicalFile,"clipboard-sync-staging")
    fun clearStages(context: Context) = SyncImageStaging.clear(stagingDirectory(context))
    fun stage(context: Context, body: ByteArray): Staged {
        val info=ImagePayload.inspect(body); validateImageBody(body)
        return Staged(SyncImageStaging.stage(stagingDirectory(context),ImagePayload.data(body)),info.mime,if(info.format==ImagePayload.PNG) "png" else "jpg")
    }
    fun discard(image: Staged?) { image?.file?.delete() }
    fun publish(context: Context, image: Staged, valid: () -> Boolean): Cached? {
        val dir=File(context.filesDir.canonicalFile,"clipboard-sync/images")
        val file=SyncImageStaging.publish(image.file,dir,image.extension,valid) ?: return null
        dir.listFiles()?.filter { it.name.matches(Regex("image-[0-9a-f-]{36}\\.(png|jpg)")) }?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { it.delete() }
        return Cached(file,FileProvider.getUriForFile(context,context.packageName+".clipboard-sync.images",file),image.mime)
    }
    fun list(context: Context): List<Cached> = File(context.filesDir.canonicalFile,"clipboard-sync/images")
        .listFiles()?.filter { it.name.matches(Regex("image-[0-9a-f-]{36}\\.(png|jpg)")) }
        ?.sortedByDescending { it.lastModified() }?.map { file ->
            Cached(file,FileProvider.getUriForFile(context,context.packageName+".clipboard-sync.images",file),if(file.extension=="png") "image/png" else "image/jpeg")
        }.orEmpty()
    fun latest(context: Context): Cached? = list(context).firstOrNull()
    fun copy(context: Context, image: Cached): Boolean = image.uri != Uri.EMPTY && runCatching {
        ClipboardGuard.trySetPrimaryClip(context, ClipData.newUri(context.contentResolver, "同步图片", image.uri))
    }.getOrDefault(false)
    fun apply(context: Context, type: Int, body: ByteArray) {
        if(type==ClipboardPayloadType.TEXT) ClipboardGuard.setPrimaryClip(context, ClipData.newPlainText("同步文本",String(body,Charsets.UTF_8)))
        else error("Images must be staged and published under the receive guard")
    }
}
