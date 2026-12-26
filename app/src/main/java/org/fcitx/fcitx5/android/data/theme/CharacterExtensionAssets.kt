// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import org.fcitx.fcitx5.android.BuildConfig
import org.json.JSONObject
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Extension artwork (`theme/ext/v1` and `theme/ext/v2`): one event pose bitmap, or one animation
 * sheet plus its frame rects.
 *
 * Decoding is never done on the caller's thread: [preload] warms the byte-bounded caches on a
 * single background executor and [pose]/[animation] only hand back what is already cached. A tap
 * therefore either draws a ready frame or skips the reaction (see `MascotArtworkView.playAction`),
 * instead of decoding a 2 MiB sheet on the main thread and freezing the settings page.
 */
object CharacterExtensionAssets {
    private const val ROOT = "theme/ext/v1"
    private const val ROOT_V2 = "theme/ext/v2"
    private const val TOOL_FRAMES = 8
    private const val TOOL_FRAME_MS = 130L

    /** Sampling rate used for every extension decode; part of the cache key. */
    private const val SAMPLE = 1

    private const val MIB = 1024 * 1024

    // A trimmed pose is at most 512x512 ARGB (1 MiB) and a sheet 1024x512 (2 MiB). Bound both
    // caches by a fraction of the app heap so a long session cannot pin every pack in memory.
    private val poseCacheBytes = (Runtime.getRuntime().maxMemory() / 32L)
        .coerceIn(4L * MIB, 8L * MIB).toInt()
    private val sheetCacheBytes = (Runtime.getRuntime().maxMemory() / 16L)
        .coerceIn(6L * MIB, 16L * MIB).toInt()

    private val poses = object : LruCache<String, Bitmap>(poseCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val sheets = object : LruCache<String, Sheet>(sheetCacheBytes) {
        override fun sizeOf(key: String, value: Sheet) = value.bitmap.byteCount
    }
    private val loading = ConcurrentHashMap.newKeySet<String>()
    private val decodeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "character-ext-decode").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())


    data class Frame(val rect: Rect, val durationMs: Long)

    data class Sheet(val bitmap: Bitmap, val frames: List<Frame>, val loop: Boolean)

    // Keep the stable family ID in settings and animation dispatch.
    fun characterName(context: Context, family: Int): String? = if (family == 1) "nankanhai" else null

    /** Event pose for [action], only if it is already decoded; otherwise null. */
    fun pose(context: Context, family: Int, action: CharacterActionPolicy.Action): Bitmap? {
        val character = characterName(context, family) ?: return null
        val name = action.pose ?: return null
        val cached = poses.get(poseKey(character, name)) ?: poses.get(stateKey(character, name))
        if (cached != null) ArtworkCacheTelemetry.hit(ArtworkCacheTelemetry.Kind.CHARACTER_POSE)
        return cached
    }

    /** Animation sheet for [action], only if it is already decoded; otherwise null. */
    fun animation(context: Context, family: Int, action: CharacterActionPolicy.Action): Sheet? {
        if (MemoryPressurePolicy.isExtremeLowMemory(context)) return null
        val character = characterName(context, family) ?: return null
        val name = action.animation ?: return null
        val cached = sheets.get(sheetKey(character, name)) ?: sheets.get(toolKey(character, name))
        if (cached != null) ArtworkCacheTelemetry.hit(ArtworkCacheTelemetry.Kind.CHARACTER_SHEET)
        return cached
    }

    /**
     * Decodes the poses and sheets needed by [actions] on the background executor.
     *
     * [onReady] is posted to the main thread once every distinct asset has been attempted. Callers
     * must not assume that a particular action became available: a missing pack, memory pressure or
     * a decode failure simply leaves the corresponding lookup returning null, and the view skips
     * the reaction rather than drawing a scaled placeholder.
     */
    fun preload(
        context: Context,
        family: Int,
        actions: Collection<CharacterActionPolicy.Action>,
        onReady: (() -> Unit)? = null
    ) {
        val app = context.applicationContext
        val character = characterName(app, family) ?: return
        if (MemoryPressurePolicy.isExtremeLowMemory(app)) return
        val jobs = LinkedHashMap<String, () -> Unit>()
        for (action in actions) {
            val poseName = action.pose
            if (poseName != null && pose(poses, character, poseName) == null) {
                val key = poseKey(character, poseName)
                if (!jobs.containsKey(key)) {
                    jobs[key] = { decodePoseBlocking(app, character, poseName) }
                }
            }
            val animationName = action.animation
            if (animationName != null && sheet(character, animationName) == null) {
                val key = sheetKey(character, animationName)
                if (!jobs.containsKey(key)) {
                    jobs[key] = { decodeSheetBlocking(app, character, animationName) }
                }
            }
        }
        if (jobs.isEmpty()) {
            onReady?.let { callback -> main.post { callback() } }
            return
        }
        val started = SystemClock.uptimeMillis()
        val remaining = AtomicInteger(jobs.size)
        for (job in jobs.values) {
            decodeExecutor.execute {
                runCatching(job)
                if (remaining.decrementAndGet() == 0) {
                    val elapsed = SystemClock.uptimeMillis() - started
                    if (BuildConfig.DEBUG) {
                        Timber.d(
                            "character ext preload: %s assets=%d in %d ms (poseCache=%d KiB sheetCache=%d KiB)",
                            character, jobs.size, elapsed,
                            poses.size() / 1024, sheets.size() / 1024
                        )
                    }
                    onReady?.let { callback -> main.post { callback() } }
                }
            }
        }
    }

    private fun pose(cache: LruCache<String, Bitmap>, character: String, name: String): Bitmap? =
        cache.get(poseKey(character, name)) ?: cache.get(stateKey(character, name))

    private fun sheet(character: String, name: String): Sheet? =
        sheets.get(sheetKey(character, name)) ?: sheets.get(toolKey(character, name))

    private fun decodePoseBlocking(app: Context, character: String, name: String) {
        val v1 = "$ROOT/$character/poses/$name.webp"
        val v2 = "$ROOT_V2/$character/states/$name.webp"
        val path = if (assetExists(app, v1)) v1 else v2
        val key = "$path@$SAMPLE"
        if (poses.get(key) != null || !loading.add(key)) return
        var decoded: Bitmap? = null
        try {
            decoded = app.assets.open(path).use { stream ->
                BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = SAMPLE })
            }?.let { trimTransparent(it) }
            if (decoded == null) {
                MissingAssetPolicy.report(MissingAssetPolicy.Kind.CHARACTER_ART, path)
            } else {
                ArtworkCacheTelemetry.miss(ArtworkCacheTelemetry.Kind.CHARACTER_POSE)
                poses.put(key, decoded)
            }
        } catch (e: Exception) {
            MissingAssetPolicy.report(MissingAssetPolicy.Kind.CHARACTER_ART, path)
            Timber.w(e, "Character pose could not load: $path")
        } finally {
            loading.remove(key)
        }
    }

    private fun decodeSheetBlocking(app: Context, character: String, name: String) {
        val v1Path = "$ROOT/$character/animations/${name}_8f.webp"
        if (assetExists(app, v1Path) && decodeV1Sheet(app, character, name, v1Path) != null) return
        decodeToolSheetBlocking(app, character, name)
    }

    private fun decodeV1Sheet(app: Context, character: String, name: String, path: String): Sheet? {
        val key = "$path@$SAMPLE"
        if (sheets.get(key) != null || !loading.add(key)) return null
        return try {
            decodeSheetWithMetadata(app, character, name, path, key)
        } catch (e: Exception) {
            MissingAssetPolicy.report(MissingAssetPolicy.Kind.CHARACTER_ART, path)
            Timber.w(e, "Character animation sheet could not load: $path")
            null
        } finally {
            loading.remove(key)
        }
    }

    private fun decodeSheetWithMetadata(
        app: Context,
        character: String,
        name: String,
        path: String,
        key: String
    ): Sheet? {
        val framesJson = app.assets.open("$ROOT/index.json").bufferedReader().use { JSONObject(it.readText()) }
            .getJSONObject("characters").getJSONObject(character)
            .getJSONObject("animations").getJSONObject(name)
        val bitmap = app.assets.open(path).use { stream ->
            BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = SAMPLE })
        } ?: return null
        val frames = framesJson.getJSONArray("frames")
        val list = ArrayList<Frame>(frames.length())
        for (i in 0 until frames.length()) {
            val frame = frames.getJSONObject(i)
            val r = frame.getJSONArray("rect")
            list += Frame(Rect(r.getInt(0), r.getInt(1), r.getInt(2), r.getInt(3)), frame.getLong("durationMs"))
        }
        require(list.isNotEmpty() && list.all { it.rect.width() > 0 && it.rect.height() > 0 })
        ArtworkCacheTelemetry.miss(ArtworkCacheTelemetry.Kind.CHARACTER_SHEET)
        val sheet = Sheet(bitmap, list, framesJson.optBoolean("loop", false))
        // Warm the painted bounds before publishing the sheet, so the first draw is a map lookup.
        ArtworkBounds.warm(bitmap, list.map { it.rect })
        sheets.put(key, sheet)
        return sheet
    }

    /**
     * Tool sequences from the v2 extension pack (`theme/ext/v2/<character>/<tool>_8f.webp`): eight
     * equal frames laid out 4x2. Kept as the fallback for action names that have no v1 sheet.
     */
    private fun decodeToolSheetBlocking(app: Context, character: String, tool: String) {
        // Same pixels as thinking, but retain the tool's own frame timing and loop policy.
        val shared = character == "nankanhai" && tool == "handwriting"
        val path = if (shared) "$ROOT/$character/animations/thinking_8f.webp"
            else "$ROOT_V2/$character/${tool}_8f.webp"
        val key = toolKey(character, tool)
        if (sheets.get(key) != null || !loading.add(key)) return
        try {
            val cached = if (shared) sheets.get(sheetKey(character, "thinking")) else null
            if (cached == null && !assetExists(app, path)) return
            val bitmap = cached?.bitmap ?: app.assets.open(path).use { stream ->
                BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = SAMPLE })
            } ?: return
            val columns = if (bitmap.width == bitmap.height * 2) 4 else TOOL_FRAMES
            val rows = TOOL_FRAMES / columns
            val frameWidth = bitmap.width / columns
            val frameHeight = bitmap.height / rows
            if (frameWidth <= 0 || frameHeight <= 0) return
            val frames = (0 until TOOL_FRAMES).map { index ->
                val column = index % columns
                val row = index / columns
                Frame(
                    Rect(column * frameWidth, row * frameHeight, (column + 1) * frameWidth, (row + 1) * frameHeight),
                    TOOL_FRAME_MS
                )
            }
            ArtworkCacheTelemetry.miss(ArtworkCacheTelemetry.Kind.CHARACTER_SHEET)
            val sheet = Sheet(bitmap, frames, true)
            ArtworkBounds.warm(bitmap, frames.map { it.rect })
            sheets.put(key, sheet)
        } catch (e: Exception) {
            MissingAssetPolicy.report(MissingAssetPolicy.Kind.CHARACTER_ART, path)
            Timber.w(e, "Character tool sheet could not load: $path")
        } finally {
            loading.remove(key)
        }
    }

    private fun assetExists(context: Context, path: String): Boolean =
        runCatching { context.assets.open(path).close() }.isSuccess

    private fun poseKey(character: String, name: String) = "$ROOT/$character/poses/$name.webp@$SAMPLE"

    private fun stateKey(character: String, name: String) = "$ROOT_V2/$character/states/$name.webp@$SAMPLE"

    private fun sheetKey(character: String, name: String) = "$ROOT/$character/animations/${name}_8f.webp@$SAMPLE"

    private fun toolKey(character: String, name: String) = "$ROOT_V2/$character/${name}_8f.webp@$SAMPLE"

    /**
     * Extension art is authored with generous transparent margins, so a pose drawn edge to edge
     * still looks one size smaller than the base stance. Trim to the painted pixels once at decode
     * time and both layers scale from the same box.
     */
    private fun trimTransparent(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((pixels[row + x] ushr 24) > 8) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return source
        if (left == 0 && top == 0 && right == w - 1 && bottom == h - 1) return source
        val cropped = Bitmap.createBitmap(source, left, top, right - left + 1, bottom - top + 1)
        if (cropped !== source) source.recycle()
        return cropped
    }

    /** Drops decoded extension artwork on demand; entries rebuild from assets. */
    fun clear() {
        poses.evictAll()
        sheets.evictAll()
    }

    fun trim(context: Context, family: Int) {
        val character = characterName(context, family) ?: return
        // A canvas or a view may still own a reference after eviction.
        // Let Android release backing storage after the last draw completes.
        poses.snapshot().keys.filter { it.contains("/$character/") }
            .forEach { poses.remove(it) }
        sheets.snapshot().keys.filter { it.contains("/$character/") }
            .forEach { sheets.remove(it) }
    }
}
