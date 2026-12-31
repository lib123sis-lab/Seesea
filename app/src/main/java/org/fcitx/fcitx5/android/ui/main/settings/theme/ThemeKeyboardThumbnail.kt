/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.CelestialBackdrop
import org.fcitx.fcitx5.android.data.theme.hasGradient
import org.fcitx.fcitx5.android.data.theme.KeyboardAppearance
import org.fcitx.fcitx5.android.data.theme.SceneryPhoto
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop
import org.fcitx.fcitx5.android.input.keyboard.KeyboardSizing
import timber.log.Timber
import java.io.File
import kotlin.math.roundToInt

/** Cache a complete still, or just the keys for a category card with a moving backdrop. */
internal object ThemeKeyboardThumbnail {
    fun trim() = cache.evictAll()

    private data class CacheKey(
        val appearance: KeyboardAppearance,
        val width: Int, val height: Int,
        val displayWidth: Int, val deckHeight: Int, val side: Int, val bottom: Int,
        val glass: Boolean, val revision: Long, val numberRow: Boolean,
        val langSwitch: Boolean, val uppercase: Boolean, val configuration: Int,
        val photoRevision: Long, val motion: Boolean
    )

    private val decoders = Semaphore(2)
    private val cache = object : LruCache<CacheKey, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: CacheKey, value: Bitmap) = value.byteCount
    }

    // Layout used to construct every visible TextKeyboard synchronously. Keep real views
    // on the UI thread, but allow the gallery to paint and process touches between misses.
    private val queue = linkedMapOf<ImageView, () -> Unit>()
    private var pending = false
    private fun pump() {
        if (pending || queue.isEmpty()) return
        pending = true
        android.view.Choreographer.getInstance().postFrameCallback {
            pending = false
            while (queue.isNotEmpty()) {
                val view = queue.keys.first()
                val task = queue.remove(view) ?: continue
                if (view.isAttachedToWindow) {
                    task()
                    break
                }
            }
            pump()
        }
    }

    fun cancel(view: ImageView) {
        (view.getTag(R.id.thumbnail_request) as? Request)?.cancel()
        (view as? GallerySceneView)?.clearScene()
    }

    internal fun hasGalleryMotion(theme: Theme): Boolean = theme.hasGradient || CelestialBackdrop.isUniverse(theme) ||
        (SceneryPhoto.supported(theme) && SceneryPhoto.hasWater(theme.name))

    /** Paused gradients use the static cache and never subscribe to the gallery frame clock. */
    internal fun animatedGalleryAppearance(saved: KeyboardAppearance): KeyboardAppearance? = when {
        saved.theme.hasGradient -> saved.takeIf { it.style.gradientMotion }
        hasGalleryMotion(saved.theme) -> saved.copy(style = saved.style.copy(celestialMotion = true, waterMotion = true))
        else -> null
    }

    fun bind(view: ImageView, theme: Theme, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return cancel(view)
        val ctx = view.context
        val saved = KeyboardAppearance.capture(ctx, theme, ThemeManager.prefs.keyBorder.getValue())
        val animated = if (view is GallerySceneView) animatedGalleryAppearance(saved) else null
        val motion = animated != null
        val appearance = animated ?: saved
        val size = KeyboardSizing.preview(ctx)
        val prefs = AppPrefs.getInstance().keyboard
        val photo = (appearance.theme as? Theme.Custom)?.backgroundImage
        val key = CacheKey(appearance, width, height, ctx.resources.displayMetrics.widthPixels,
            size.keyboardHeightPx, size.sidePaddingPx, size.bottomPaddingPx,
            ThemeManager.glassFor(appearance.style), ThemeManager.styleRevision, prefs.showNumberRow.getValue(),
            prefs.showLangSwitchKey.getValue(), prefs.keepLettersUppercase.getValue(),
            ctx.resources.configuration.hashCode(), photo?.let { File(it.croppedFilePath).lastModified() } ?: 0L,
            motion)
        // RecyclerView may bind the same holder twice during measurement.
        // Preserve its in-flight decode only while every visual input agrees.
        if ((view.getTag(R.id.thumbnail_request) as? Request)?.key == key) return
        cancel(view)
        // Cached keys still need a fresh, independently owned renderer after recycling.
        val cached = if (motion) null else cache.get(key)
        view.setImageBitmap(cached)
        if (cached == null) {
            view.setImageDrawable(ColorDrawable(theme.keyboardColor))
            val request = Request(view, key)
            view.setTag(R.id.thumbnail_request, request)
            view.addOnAttachStateChangeListener(request)
            if (view.isAttachedToWindow) request.onViewAttachedToWindow(view)
        }
    }

    private class Request(val view: ImageView, val key: CacheKey) : View.OnAttachStateChangeListener {
        private var job: Job? = null

        override fun onViewDetachedFromWindow(v: View) {
            queue.remove(view)
            job?.cancel()
            job = null
        }

        fun cancel() {
            onViewDetachedFromWindow(view)
            view.removeOnAttachStateChangeListener(this)
            view.setTag(R.id.thumbnail_request, null)
        }

        override fun onViewAttachedToWindow(v: View) {
            val theme = key.appearance.theme
            val asset = (theme as? Theme.Builtin)?.backgroundAsset
            val custom = (theme as? Theme.Custom)?.backgroundImage
            if (!key.motion) cache.get(key)?.let {
                cancel()
                view.setImageBitmap(it)
                return
            }
            if (asset == null && custom == null) {
                enqueue(scene = if (key.motion && theme.hasGradient)
                    key.appearance.backdrop(view.context, allowMotion = true) else null)
                return
            }
            // Some dialog windows have no view-tree owner. Detach and rebind cancel this job.
            val scope = view.findViewTreeLifecycleOwner()?.lifecycleScope ?: CoroutineScope(Dispatchers.Main.immediate)
            job = scope.launch {
                decoders.withPermit {
                    // Another holder can finish rendering while this request waits.
                    if (!key.motion) cache.get(key)?.let {
                        cancel()
                        view.setImageBitmap(it)
                        return@withPermit
                    }
                    val poster = asset?.let { withContext(Dispatchers.IO) { ThemeSceneryBackdrop.previewBitmap(it) } }
                    val photo = custom?.let { source ->
                        withContext(Dispatchers.IO) {
                            try {
                                source.toDrawable()
                            } catch (e: java.io.IOException) {
                                Timber.w(e, "Could not read the custom keyboard background")
                                null
                            } ?: ColorDrawable(theme.keyboardColor)
                        }
                    }
                    val scene = if (key.motion && poster != null) {
                        key.appearance.backdrop(view.context, allowMotion = true, poster = poster).also {
                            if (it is SceneryPhoto) withContext(Dispatchers.Default) { it.prepareGallery() }
                        }
                    } else null
                    enqueue(photo, poster, scene, cacheable = (asset == null || poster != null) &&
                        (custom == null || photo !is ColorDrawable))
                }
            }
        }

        private fun enqueue(photo: Drawable? = null, poster: Bitmap? = null, scene: Drawable? = null,
            cacheable: Boolean = true) {
            queue[view] = {
                cancel()
                val bitmap = (if (cacheable) cache.get(key) else null) ?: try {
                    val backdrop = if (scene != null) ColorDrawable(android.graphics.Color.TRANSPARENT)
                        else key.appearance.backdrop(view.context, photo, poster = poster)
                    render(view.context, key.appearance.theme, backdrop, key.width, key.height)
                        .also { if (cacheable) cache.put(key, it) }
                } catch (e: RuntimeException) {
                    Timber.w(e, "Could not render keyboard thumbnail")
                    null
                }
                if (bitmap != null) {
                    view.setImageBitmap(bitmap)
                    if (scene != null && view is GallerySceneView) {
                        val ctx = view.context
                        val height = KeyboardPreviewUi.heightPx(ctx, KeyboardSizing.preview(ctx), key.glass)
                        view.bindScene(scene, KeyboardPreviewUi.backdropTopPx(ctx, key.glass).toFloat() / height, key.appearance.style)
                    }
                }
            }
            pump()
        }
    }

    internal fun render(ctx: Context, theme: Theme, backdrop: Drawable, width: Int, height: Int): Bitmap {
        val preview = KeyboardPreviewUi(ctx, theme, backdrop)
        preview.recalculateSize()
        val w = preview.intrinsicWidth
        val h = preview.intrinsicHeight
        val scale = minOf(width.toFloat() / w, height.toFloat() / h)
        // Draw at the preview's logical resolution without allocating a screen-size bitmap per tile.
        val bitmap = Bitmap.createBitmap((w * scale).roundToInt().coerceAtLeast(1),
            (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        preview.root.apply {
            measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            layout(0, 0, w, h)
            draw(canvas)
        }
        return bitmap
    }
}
