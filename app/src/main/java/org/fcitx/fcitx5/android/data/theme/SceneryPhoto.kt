// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs
import kotlinx.coroutines.*
import kotlin.math.*

/** Camera and shore stay fixed. Reflections and tidal foam move in photo coordinates. */
internal class SceneryPhoto(
    base: Drawable, private val scene: String, private val asset: String,
    style: KeycapStyle, private val animate: Boolean
) : DrawableWrapper(base) {
    companion object {
        fun supported(theme: Theme) = theme is Theme.Builtin && theme.backgroundAsset != null &&
            (ThemeManager.SceneryThemes.any { it.backgroundAsset == theme.backgroundAsset } ||
                ThemeManager.LandmarkThemes.any { it.backgroundAsset == theme.backgroundAsset })
        private fun liveAsset(name: String) = when (name) {
            "Putuo" -> "theme/scenery/anqing-motion.webp" // Legacy id for Anqing
            "Guilin", "Erhai" -> "theme/scenery/${name.lowercase()}-motion.webp"
            else -> null
        }

        fun hasWater(name: String) = when (name) {
            "Sanxia", "Hutiaoxia", "Qiantang", "Seine", "Thames" -> true
            else -> android.os.Build.VERSION.SDK_INT >= 28 && liveAsset(name) != null
        }
    }

    var tone = style.tone
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    private val clipAsset = if (animate) liveAsset(scene) else null
    private val livePhoto = clipAsset != null
    private var live: Drawable? = null
    private var liveJob: Job? = null
    private var shoreBlend: Paint? = null
    private var foreground: RiverForeground? = null
    private var bitmap: Bitmap? = null
    private var loading: Job? = null
    private var crop: GalleryCrop? = null
    private val photo = Paint(Paint.FILTER_BITMAP_FLAG)
    private var queued = false
    private val frame = Runnable {
        queued = false
        invalidateSelf()
    }
    private val sceneWidth = if (scene == "Qiantang") 960f else 1440f
    private val sceneHeight = if (scene == "Qiantang") 749f else 720f
    private var checkAt = 0L
    private var delayMs = 0L
    private var last = 0L
    private var elapsed = 0L
    private val tide = scene == "Qiantang"
    private val gorge = scene == "Hutiaoxia"
    private val water = Path().apply {
        if (animate && !livePhoto) {
            val points = when {
                tide -> intArrayOf(0,185, 960,185, 960,749, 0,749)
                // Coordinates in the normalized 1440 × 720 photo plane.
                gorge -> intArrayOf(980,563, 1010,571, 1037,582, 1068,589, 1078,596,
                    1075,606, 1100,617, 1113,635, 1126,647, 1100,630, 1074,616,
                    1043,601, 1032,591, 1020,590, 1002,575)
                scene == "Thames" -> intArrayOf(0,572, 387,572, 394,591, 811,593,
                    815,573, 849,573, 853,582, 1206,582, 1214,575, 1440,575, 1440,720, 0,720)
                scene == "Seine" -> intArrayOf(185,553, 630,553, 963,558, 1214,557,
                    1218,551, 1440,551, 1440,720, 678,720, 666,702, 639,703, 630,720,
                    435,720, 365,687, 339,627, 275,622, 253,607, 221,610, 203,633, 183,626)
                // Keep the cabin, mast, mooring lines and gangway outside the current.
                else -> intArrayOf(0,383, 1100,389, 1133,427, 942,463, 883,474,
                    870,493, 770,512, 754,538, 944,566, 970,582, 950,614,
                    657,545, 637,472, 618,514, 573,478, 512,478, 498,442,
                    459,439, 438,481, 350,485, 321,511, 301,542, 252,542,
                    246,519, 181,517, 166,496, 151,520, 112,523, 77,510, 50,535, 0,540)
            }
            moveTo(points[0].toFloat(), points[1].toFloat())
            for (i in 2 until points.size step 2) lineTo(points[i].toFloat(), points[i+1].toFloat())
            close()
            if (scene == "Sanxia") {
                moveTo(0f, 610f)
                lineTo(244f, 590f)
                lineTo(451f, 581f)
                lineTo(517f, 637f)
                lineTo(311f, 662f)
                lineTo(212f, 620f)
                lineTo(158f, 619f)
                lineTo(0f, 664f)
                close()
            }
        }
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        if (!visible) {
            stopClip()
            loading?.cancel()
            loading = null
            unscheduleSelf(frame)
            queued = false
            last = 0
        }
        checkAt = 0
        return super.setVisible(visible, restart)
    }

    private fun stopClip() {
        liveJob?.cancel()
        liveJob = null
        (live as? android.graphics.drawable.Animatable)?.stop()
        live?.callback = null
        live = null
    }

    private fun visibleTo(host: View) = callback === host && isVisible &&
        host.isAttachedToWindow && host.isShown && host.windowVisibility == View.VISIBLE &&
        (host !is KeyboardBackdropImage || host.sessionActive)

    private fun drawClip(canvas: Canvas, image: Bitmap) {
        if (android.os.Build.VERSION.SDK_INT < 28) return
        val host = callback as? View ?: return
        val context = host.context.applicationContext
        if (!visibleTo(host)) {
            stopClip()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now >= checkAt) {
            val power = context.getSystemService(PowerManager::class.java)
            if (!power.isInteractive || PowerSavePrefs.animationsPaused(context) || ScenePower.constrained(context) ||
                org.fcitx.fcitx5.android.design.MotionSpec.reduceMotion(context)) {
                stopClip()
                return
            }
            checkAt = now + 1000L
        }
        if (liveJob == null) {
            liveJob = CoroutineScope(Dispatchers.Main).launch {
                val clip = withContext(Dispatchers.IO) {
                    try {
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.assets,
                            requireNotNull(clipAsset)))
                    } catch (_: java.io.IOException) { null }
                    catch (_: IllegalArgumentException) { null }
                } ?: return@launch
                if (!visibleTo(host)) {
                    liveJob = null
                    return@launch
                }
                clip.alpha = if (scene == "Putuo") 160 else 238
                clip.callback = this@SceneryPhoto
                live = clip
                invalidateSelf()
            }
        }
        live?.let { clip ->
            // The stabilized Guilin video covers the lower 1728 of 2448 photo rows.
            val clipTop = if (scene == "Guilin") image.height * 720 / 2448 else 0
            clip.setBounds(0, clipTop, image.width, image.height)
            if (clip is android.graphics.drawable.Animatable && !clip.isRunning) clip.start()
            // Anchor the skyline to the still frame; fade in the live water below it.
            val top = image.height * when (scene) {
                "Guilin" -> .58f
                "Erhai" -> .46f
                else -> .63f
            }
            val bottom = top + image.height * (if (scene == "Putuo") .11f else .055f)
            val width = image.width.toFloat()
            val blend = shoreBlend ?: Paint(Paint.FILTER_BITMAP_FLAG).apply {
                // Blend a narrow band of the stationary photograph back over the moving
                // water. Both shaders use photo coordinates, even during keyboard resize.
                shader = ComposeShader(
                    BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP),
                    LinearGradient(0f, top, 0f, bottom, Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP),
                    PorterDuff.Mode.DST_IN
                )
            }.also { shoreBlend = it }
            val layer = canvas.save()
            canvas.clipRect(0f, top, width, image.height.toFloat())
            clip.draw(canvas)
            canvas.drawRect(0f, top, width, bottom, blend)
            val anchors = foreground ?: RiverForeground(scene, image).also { foreground = it }
            anchors.draw(canvas)
            canvas.restoreToCount(layer)
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        crop = null
    }

    override fun draw(canvas: Canvas) {
        val image = bitmap
        if (image == null) {
            super.draw(canvas)
            if (loading == null && isVisible && callback != null) {
                loading = CoroutineScope(Dispatchers.Main).launch {
                    val decoded = withContext(Dispatchers.IO) { ThemeSceneryBackdrop.bitmap(asset) }
                    if (decoded != null) {
                        if (animate && !livePhoto && flow == null) {
                            val mask = Path(water)
                            flow = withContext(Dispatchers.Default) {
                                RiverCurrent(scene, mask, sceneWidth, sceneHeight)
                            }
                        }
                        // Publish together so a hide during mesh setup cannot strand a still frame.
                        bitmap = decoded
                        invalidateSelf()
                    }
                }
            }
            return
        }
        if (bounds.isEmpty) return
        val save = canvas.save()
        canvas.clipRect(bounds)
        val framing = crop ?: GalleryCrop.forPhoto(scene, image.width, image.height,
            bounds.width(), bounds.height()).also { crop = it }
        canvas.translate(bounds.left + framing.left, bounds.top + framing.top)
        canvas.scale(framing.scale, framing.scale)
        canvas.drawBitmap(image, 0f, 0f, photo)
        if (livePhoto) {
            drawClip(canvas, image)
        } else if (animate && flow != null) {
            canvas.scale(image.width / sceneWidth, image.height / sceneHeight)
            drawWater(canvas, image)
        }
        canvas.restoreToCount(save)
        drawTone(canvas)
    }

    private fun drawTone(canvas: Canvas) {
        if (tone != 0) {
            val alpha = abs(tone) * 178 / 100
            photo.color = if (tone > 0) Color.WHITE else Color.BLACK
            photo.alpha = alpha
            canvas.drawRect(bounds, photo)
            photo.alpha = 255
        }
    }

    // Allocate the mesh only for visible animated stills. Real footage has its own clock.
    private var flow: RiverCurrent? = null

    internal fun drawCurrent(canvas: Canvas, image: Bitmap, time: Double) {
        if (!animate || livePhoto) return
        val current = flow ?: RiverCurrent(scene, water, sceneWidth, sceneHeight).also { flow = it }
        current.draw(canvas, image, time)
    }

    private fun drawWater(canvas: Canvas, image: Bitmap) {
        val host = callback as? View ?: return
        if (!visibleTo(host)) return
        val now = SystemClock.uptimeMillis()
        if (now >= checkAt) {
            val power = host.context.getSystemService(PowerManager::class.java)
            if (!power.isInteractive || PowerSavePrefs.animationsPaused(host.context) ||
                org.fcitx.fcitx5.android.design.MotionSpec.reduceMotion(host.context)) {
                last = 0
                return
            }
            val constrained = power.isPowerSaveMode || ScenePower.constrained(host.context)
            delayMs = SceneFramePolicy.intervalMs(true, constrained).toLong()
            checkAt = now + 2000
        }
        val interval = (host as? KeyboardBackdropImage)?.typingBudget?.interval(delayMs, now) ?: delayMs
        if (interval <= 0) return
        if (SceneFramePolicy.due(last, now, interval)) {
            if (last > 0) elapsed += (now - last).coerceIn(0L, 250L)
            last = now
        }
        // A Choreographer callback can arrive before the requested deadline.
        // Always rearm a consumed callback, even if this draw reused the prior mesh.
        if (!queued) {
            queued = true
            scheduleSelf(frame, last + interval)
        }
        drawCurrent(canvas, image, elapsed * .001)
    }
}
