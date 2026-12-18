// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import timber.log.Timber
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView.Pose

/** One asynchronous load per family. A memory trim invalidates pending decodes. */
internal object MascotAtlasCache {
    data class Atlas(val bitmap: Bitmap, val frames: Map<Pose, Rect>)
    private val atlases = ConcurrentHashMap<Int, Atlas>()
    var generation = 0L
        private set

    /** Called on the UI thread. A visible view requests its family again on draw. */
    internal fun trimAtlases() {
        atlases.clear()
        generation++
    }
    private val lock = Any()
    private val loading = mutableSetOf<Int>()
    private val waiting = mutableMapOf<Int, MutableList<WeakReference<MascotArtworkView>>>()
    private val main = Handler(Looper.getMainLooper())
    operator fun get(family: Int): Atlas? = atlases[family]

    fun detach(view: MascotArtworkView) {
        synchronized(lock) {
            waiting.values.forEach { queue ->
                queue.removeAll { ref -> ref.get().let { it == null || it === view } }
            }
        }
    }

    fun request(view: MascotArtworkView, family: Int) {
        if (family !in 0..2 || atlases.containsKey(family)) return
        synchronized(lock) {
            val queue = waiting.getOrPut(family) { mutableListOf() }
            queue.removeAll { it.get() == null || it.get() === view }
            queue.add(WeakReference(view))
            if (!loading.add(family)) return
        }
        val started = generation
        val assets = view.context.applicationContext.assets
        Thread({
            var result: Atlas? = null
            var bitmap: Bitmap? = null
            try {
                val base = "theme/v057/scenes/penguin"
                val meta = assets.open("$base.json").bufferedReader().use { JSONObject(it.readText()) }
                bitmap = assets.open("$base.webp").use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 })
                } ?: error("Cannot decode character atlas")
                val sx = bitmap.width.toFloat() / meta.getInt("width")
                val sy = bitmap.height.toFloat() / meta.getInt("height")
                val frames = meta.getJSONArray("frames")
                val indexed = mutableMapOf<Pose, Rect>()
                for (i in 0 until frames.length()) {
                    val frame = frames.getJSONObject(i)
                    val pose = Pose.entries.first { it.name.equals(frame.getString("pose"), true) }
                    val r = frame.getJSONArray("rect")
                    val rect = Rect((r.getInt(0)*sx).toInt(), (r.getInt(1)*sy).toInt(),
                        (r.getInt(2)*sx).toInt(), (r.getInt(3)*sy).toInt())
                    require(rect.width() > 0 && rect.height() > 0 && rect.left >= 0 && rect.top >= 0 &&
                        rect.right <= bitmap.width && rect.bottom <= bitmap.height)
                    require(indexed.put(pose, rect) == null) { "Duplicate scene" }
                }
                require(indexed.keys == Pose.entries.toSet()) { "Incomplete character scenes" }
                // Painted bounds are needed before the first frame is drawn; compute them here,
                // on the atlas worker, instead of scanning pixels during the first tap.
                ArtworkBounds.warm(bitmap, indexed.values.toList())
                result = Atlas(bitmap, indexed)
            } catch (e: Exception) {
                bitmap?.recycle()
                Timber.w(e, "Character artwork could not load")
            }
            val ready = result
            main.post {
                synchronized(lock) {
                    if (ready != null && started == generation) atlases[family] = ready
                    loading.remove(family)
                    waiting.remove(family)?.mapNotNull { it.get() }?.forEach {
                        if (it.isAttachedToWindow) {
                            // A trim may have raced the decode while this view was queued.
                            it.atlasReady(started)
                        }
                    }
                }
            }
        }, "character-artwork-$family").apply { isDaemon = true }.start()
    }
}
