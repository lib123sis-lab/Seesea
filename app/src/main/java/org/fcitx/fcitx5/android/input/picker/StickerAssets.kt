/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.fcitx.fcitx5.android.data.theme.ArtworkCacheTelemetry
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Loads the sticker artwork bundled under `assets/emoji/`.
 *
 * The picker used to be text-only, so every entry was a plain string. Sticker groups keep the same
 * data shape and carry a [PickerData.ImageItemPrefix] marker, and this object turns the marker back
 * into a bitmap for [PickerPageUi] and into a cache file for the editor hand-off.
 */
object StickerAssets {

    private const val AssetRoot = "emoji"
    private const val CacheDirName = "picker-emoji"

    /** Bumped whenever [materialize] changes its output pixels, so an upgrade drops stale files. */
    private const val CacheVersion = 2

    /**
     * A 128px sticker decodes to 64 KiB, so an entry count says little about the memory held: the
     * budget is bytes, and [LruCache] evicts once this much decoded artwork is live. Evicted
     * bitmaps are not recycled -- a key view can still be drawing one when the cache drops it.
     */
    private const val BitmapCacheBytes = 8 * 1024 * 1024

    private val bitmapCache = object : LruCache<String, Bitmap>(BitmapCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Decodes on a background thread so a cold page cannot block the keyboard's first frame. */
    private val decodeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sticker-decode").apply { isDaemon = true }
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Temporary decode buffers for [materialize]. Only these scratch bitmaps are pooled and
     * recycled; bitmaps this object returns to the picker live in [bitmapCache] or in a view and
     * must never be recycled by a caller.
     */
    private const val ScratchMaxEntries = 2
    private const val ScratchMaxBytes = 1 * 1024 * 1024
    private val scratch = ArrayList<Bitmap>(ScratchMaxEntries)

    fun isImageItem(item: String): Boolean = item.startsWith(PickerData.ImageItemPrefix)

    fun assetPath(item: String): String = item.removePrefix(PickerData.ImageItemPrefix)

    /** A decoded bitmap for [path] already at [targetSize], or null when it is not cached yet. */
    fun cached(path: String, targetSize: Int): Bitmap? {
        if (targetSize <= 0) return null
        val cached = bitmapCache.get(cacheKey(path, targetSize))
        if (cached != null) ArtworkCacheTelemetry.hit(ArtworkCacheTelemetry.Kind.STICKER)
        return cached
    }

    fun bitmap(context: Context, path: String, targetSize: Int): Bitmap? {
        if (targetSize <= 0) return null
        val key = cacheKey(path, targetSize)
        bitmapCache.get(key)?.let {
            ArtworkCacheTelemetry.hit(ArtworkCacheTelemetry.Kind.STICKER)
            return it
        }
        val bitmap = runCatching {
            val bytes = context.assets.open("$AssetRoot/$path").use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            // Never ask for more pixels than the source has: the artwork is 96-130px per side, and
            // a slot larger than that must not make the decoder, or the view that draws the
            // result, resample it.
            val decodeTarget = minOf(targetSize, bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= decodeTarget && bounds.outHeight / (sample * 2) >= decodeTarget) {
                sample *= 2
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                // Assets are already pixel-sized artwork; letting the platform rescale them by
                // density would smear the 96–128px stickers before the picker even draws them.
                inScaled = false
            })
        }.getOrNull()
        ArtworkCacheTelemetry.miss(ArtworkCacheTelemetry.Kind.STICKER)
        if (bitmap == null) return null
        bitmapCache.put(key, bitmap)
        return bitmap
    }

    /**
     * [bitmap] on a background thread, with the result delivered on the main thread. A decoded
     * bitmap yields a synchronous callback, so a warm page still binds without a visible gap.
     */
    fun bitmapAsync(context: Context, path: String, targetSize: Int, onReady: (Bitmap?) -> Unit) {
        val deliver: (Bitmap?) -> Unit = { bitmap ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                onReady(bitmap)
            } else {
                mainHandler.post { onReady(bitmap) }
            }
        }
        cached(path, targetSize)?.let {
            deliver(it)
            return
        }
        val appContext = context.applicationContext
        decodeExecutor.execute {
            deliver(bitmap(appContext, path, targetSize))
        }
    }

    /**
     * Copies an asset into the cache directory so it can be exposed through the existing
     * FileProvider authority and handed to the target app as a content URI.
     */
    fun materialize(context: Context, path: String, inset: Float = 0f): File? {
        val dir = File(context.cacheDir, CacheDirName).apply { mkdirs() }
        // Keep the .png extension: chat apps look the MIME type up from the file name, and a name
        // ending in "@44" makes them treat the sticker as an unknown file instead of an image.
        val suffix = if (inset > 0f) "_${(inset * 100).toInt()}" else ""
        // The version tag drops files written by older builds (256px canvas, square-squashed
        // artwork) that the FileProvider would otherwise keep serving after an upgrade.
        val name = path.replace('/', '_').removeSuffix(".png") + "_v$CacheVersion" + suffix + ".png"
        val file = File(dir, name)
        if (file.length() > 0L) return file
        return runCatching {
            // Without an inset the sticker is shared exactly as shipped: re-encoding a small asset
            // only loses pixels, and decoding it here would tempt us into upscaling it to a canvas.
            if (inset <= 0f) {
                context.assets.open("$AssetRoot/$path").use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                return@runCatching file.takeIf { it.length() > 0L }
            }
            val bitmap = decodeForPadding(context, path) ?: return@runCatching null
            val output = padded(bitmap, inset)
            file.outputStream().use { stream ->
                output.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            if (output !== bitmap) output.recycle()
            recycleScratch(bitmap)
            file.takeIf { it.length() > 0L }
        }.getOrNull()
    }

    private fun cacheKey(path: String, targetSize: Int) = "$path@$targetSize"

    /**
     * Decodes the source for [materialize], reusing a pooled buffer when the decoder accepts one.
     * The source is immediately enlarged into the transparent canvas and thrown away, which makes
     * it the one place where recycling costs nothing.
     */
    private fun decodeForPadding(context: Context, path: String): Bitmap? {
        val bytes = context.assets.open("$AssetRoot/$path").use { it.readBytes() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val reusable = takeScratch(bounds.outWidth * bounds.outHeight * 4)
        if (reusable != null) {
            val decoded = runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                    inBitmap = reusable
                    inMutable = true
                    inScaled = false
                })
            }.getOrNull()
            if (decoded != null) return decoded
            // The decoder can refuse a buffer when size, config or a platform rule does not fit.
            // Keep the buffer for the next call instead of leaking it.
            recycleScratch(reusable)
            Timber.w("Could not reuse a sticker decode buffer for %s", path)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inScaled = false
            inMutable = true
        })
    }

    private fun takeScratch(bytes: Int): Bitmap? = synchronized(scratch) {
        val index = scratch.indexOfFirst {
            !it.isRecycled && it.isMutable && it.allocationByteCount >= bytes
        }
        if (index < 0) null else scratch.removeAt(index)
    }

    /** S7: drop decoded artwork on memory pressure; entries rebuild from assets on demand. */
    fun clear() {
        bitmapCache.evictAll()
        synchronized(scratch) {
            scratch.forEach { if (!it.isRecycled) it.recycle() }
            scratch.clear()
        }
    }
    private fun recycleScratch(bitmap: Bitmap) {
        if (!bitmap.isRecycled && bitmap.isMutable && bitmap.byteCount <= ScratchMaxBytes) {
            synchronized(scratch) {
                if (scratch.size < ScratchMaxEntries) {
                    scratch.add(bitmap)
                    return
                }
            }
        }
        bitmap.recycle()
    }

    /**
     * Chat clients render a received image at a fixed bubble width, so a transparent margin is the
     * only lever that makes the sticker look smaller there without cropping the artwork. [inset] is
     * the share of the canvas left empty on each side.
     */
    private fun padded(bitmap: Bitmap, inset: Float): Bitmap {
        // Grow the transparent canvas around the untouched artwork instead of redrawing the
        // artwork smaller: the source has no pixels to spare, and resampling it here (or squashing
        // a 128x130 source into a square) only softens or distorts what we share. The 0.25 cap
        // keeps an accidental large inset from producing a mostly empty PNG; the editor hand-off
        // passes 0.06.
        val scale = 1f / (1f - inset.coerceIn(0.01f, 0.25f) * 2f)
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(bitmap.width)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(bitmap.height)
        val canvas = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // Integer offsets keep the artwork on whole pixels, so drawing it is a 1:1 copy and not a
        // resample; centring may leave at most one extra transparent pixel on one side.
        val left = (width - bitmap.width) / 2
        val top = (height - bitmap.height) / 2
        android.graphics.Canvas(canvas).drawBitmap(bitmap, left.toFloat(), top.toFloat(), null)
        return canvas
    }
}
