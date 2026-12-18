// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.RequiresApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

@RequiresApi(28)
internal object ThemeVideoImporter {
    class TooLarge : java.io.IOException()
    /** Copy the complete original once. Decode just one bounded frame for static fallback. */
    suspend fun stage(context: Context, uri: Uri, dest: File, width: Int, height: Int): Pair<Bitmap, Long> {
        checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            dest.outputStream().buffered().use { output ->
                val buffer = ByteArray(128 * 1024)
                var bytes = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    bytes += n
                    if (bytes > 512L * 1024 * 1024) throw TooLarge()
                    output.write(buffer, 0, n)
                }
            }
        }
        return poster(dest, width, height, 0)
    }

    /** On a missing or undecodable source preserve the last usable PNG. */
    fun refreshPoster(bg: Theme.Custom.CustomBackground, width: Int, height: Int) {
        val dest = android.util.AtomicFile(File(bg.croppedFilePath))
        try {
            val image = poster(File(bg.srcFilePath), width, height, bg.videoStartMs).first
            val pending = dest.startWrite()
            try {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, pending))
                dest.finishWrite(pending)
            } catch (failure: Exception) {
                dest.failWrite(pending)
                throw failure
            }
        } catch (_: Exception) {
            // A static preview is still valid without a video decoder.
        }
    }

    fun poster(file: File, width: Int, height: Int, timeMs: Long): Pair<Bitmap, Long> {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.absolutePath)
            require(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
            require(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.startsWith("video/") == true)
            val nativeW = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val nativeH = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            require(nativeW in 1..8192 && nativeH in 1..8192 && nativeW.toLong() * nativeH <= 16L * 1024 * 1024)
            val duration = requireNotNull(reader.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            require(duration in 1L..Int.MAX_VALUE.toLong() && width > 0 && height > 0)
            val ratio = 1080f / max(width, height)
            val w = (width * ratio).roundToInt().coerceAtLeast(1)
            val h = (height * ratio).roundToInt().coerceAtLeast(1)
            val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val source = checkNotNull(reader.getScaledFrameAtTime(timeMs.coerceIn(0, duration - 1) * 1000,
                MediaMetadataRetriever.OPTION_CLOSEST, 1440, 1440))
            try {
                val scale = max(w.toFloat() / source.width, h.toFloat() / source.height)
                val dx = (w - source.width * scale) / 2
                val dy = (h - source.height * scale) / 2
                Canvas(frame).drawBitmap(source, null, RectF(dx, dy, w - dx, h - dy), Paint(Paint.FILTER_BITMAP_FLAG))
            } finally {
                source.recycle()
            }
            return frame to duration
        } finally {
            reader.release()
        }
    }
}
