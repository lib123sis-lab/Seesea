// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import splitties.dimensions.dp
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import org.fcitx.fcitx5.android.design.MotionSpec
import kotlin.math.abs
import kotlin.math.max

internal class VideoPoster(still: Drawable, val clip: Theme.Custom.CustomBackground,
    val style: KeycapStyle, val ink: Int = Color.WHITE) : DrawableWrapper(still)

/** The video surface lives below the keys. Ordinary themes never create a decoder or texture. */
internal class KeyboardBackdropView(context: Context, preview: Boolean = false) : FrameLayout(context) {
    private val image = KeyboardBackdropImage(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        directInputActive = true
        if (preview) sessionActive = true
    }
    private var video: ThemeVideoSurface? = null
    init { addView(image, -1, -1) }

    var sessionActive: Boolean
        get() = image.sessionActive
        set(value) {
            image.sessionActive = value
            video?.active = value
        }

    private var glassDark: Boolean? = null
    private var tint = Color.TRANSPARENT
    private var backdropDim = Color.TRANSPARENT

    /** Use one style snapshot for the scene and glass in both the IME and the theme preview. */
    fun renderBackdrop(
        palette: Theme, keyBorder: Boolean, style: KeycapStyle? = null,
        photo: Drawable? = null, artwork: Drawable? = null
    ) {
        val appearance = KeyboardAppearance.capture(context, palette, keyBorder, style)
        imageDrawable = artwork ?: appearance.backdrop(context, photo, allowMotion = true)
        applyGlassOverlay(palette, appearance.style)
    }

    fun applyGlassOverlay(palette: Theme, style: KeycapStyle = KeycapStyle.read(context, palette.name)) {
        val glass = ThemeManager.glassFor(style)
        val source = if (palette is Theme.Runtime) palette.source else palette
        // Custom images already include dimming. Apply the shared lift below glass, keys and labels.
        val dim = when {
            style.backdropLiftAlpha > 0 -> Color.argb(style.backdropLiftAlpha, 255, 255, 255)
            source is Theme.Custom && source.backgroundImage != null -> Color.TRANSPARENT
            else -> Color.argb(style.backdropDimAlpha, 0, 0, 0)
        }
        // Wash the existing image, never replace it or restart a video when the user drags.
        val primary = if (palette is Theme.Runtime) palette.accent?.color else style.primaryColor
        val tintAlpha = if (source is Theme.Custom && source.backgroundImage != null)
            32 * style.brightness.coerceAtMost(100) * source.backgroundImage.brightness / 10000 else 32
        val next = if (primary == null) Color.TRANSPARENT else (tintAlpha shl 24) or (primary and 0xffffff)
        if (backdropDim != dim || tint != next) {
            tint = next
            backdropDim = dim
            invalidate()
        }
        val celestial = CelestialBackdrop.isUniverse(source)
        image.finish = BackdropFinish.forScene(style, celestial, image.finish)
        val dark = palette.isDark.takeIf { glass }
        if (dark == glassDark) return
        glassDark = dark
        foreground = if (!glass) null else
            android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                if (palette.isDark) intArrayOf(0x54536985, 0x88252b39.toInt(), 0x65484e68, 0x88456372.toInt())
                else intArrayOf(0x98ffffff.toInt(), 0x77b5d6f6, 0x87e3d9f2.toInt(), 0x70fff0ce, 0x8db6dfec.toInt())
            ).apply {
                cornerRadius = dp(22f)
                setStroke(dp(1), 0x70ffffff)
            }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val finish = image.finish
        if (finish == null || (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated)) {
            super.dispatchDraw(canvas)
        } else {
            finish.draw(canvas, width, height) { super.dispatchDraw(it) }
        }
        if (tint != Color.TRANSPARENT) canvas.drawColor(tint)
        if (backdropDim != Color.TRANSPARENT) canvas.drawColor(backdropDim)
    }

    fun noteTap() {
        video?.noteTap()
        if (image.drawable is SceneryPhoto || image.drawable is CelestialBackdrop ||
            image.drawable is PhotoDrift) {
            image.typingBudget.tap(android.os.SystemClock.uptimeMillis())
        }
    }

    val drawable: Drawable? get() = image.drawable
    var imageDrawable: Drawable?
        get() = image.drawable
        set(value) {
            image.drawable?.takeIf { it !== value }?.setVisible(false, false)
            image.setImageDrawable(value)
            if (value !is VideoPoster) {
                image.videoLayer = null
                video?.let { it.active = false; removeView(it) }
                video = null
                return
            }
            val surface = video ?: ThemeVideoSurface(context).also {
                video = it
                addView(it, -1, -1)
                image.videoLayer = it
            }
            surface.bind(value)
            surface.active = sessionActive
        }
}

private class ThemeVideoSurface(context: Context) : FrameLayout(context), TextureView.SurfaceTextureListener {
    private val texture = TextureView(context)
    private val tint = View(context)
    private var clip: Theme.Custom.CustomBackground? = null
    private var player: MediaPlayer? = null
    private var segment: VideoSegment? = null
    private var outputSurface: Surface? = null
    private var motion = VideoMotion()
    private val sampleFrame = android.graphics.Bitmap.createBitmap(VideoMotion.W, VideoMotion.H, android.graphics.Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(VideoMotion.W * VideoMotion.H)
    private var readingFrame = false
    private var sampleAfter = 0L
    private var lastTap = 0L
    private var taps = 0
    private var dimMode = false
    private var baseTint = Color.TRANSPARENT
    private var lightInk = true
    private var baseW = 0
    private var baseH = 0
    private val transform = Matrix()
    private val resume = Runnable {
        dimMode = false
        player?.let { mp ->
            if (!seeking && segment != null) try {
                mp.start()
                post(boundary)
            } catch (_: IllegalStateException) { fail(mp) }
        }
    }

    fun noteTap() {
        val now = android.os.SystemClock.uptimeMillis()
        taps = if (now - lastTap < 450L) taps + 1 else 1
        lastTap = now
        val mp = player ?: return
        if (taps < 12 || segment == null || seeking) return
        if (!dimMode) {
            try { mp.pause() } catch (_: IllegalStateException) { fail(mp); return }
            removeCallbacks(boundary)
            dimMode = true
        }
        removeCallbacks(resume)
        postDelayed(resume, 850L)
    }

    private var failed = false
    private var seeking = false
    private var rendered = false
    var active = false
        set(value) {
            field = value
            reconcile()
        }

    init {
        alpha = .001f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(texture, -1, -1)
        addView(tint, -1, -1)
        texture.surfaceTextureListener = this
    }

    fun bind(poster: VideoPoster) {
        val style = poster.style
        val mix = abs(style.tone) * .007f
        val level = style.brightness.coerceIn(0, 100) / 100f
        val opacity = (1f - level * (1f - mix)).coerceIn(0f, 1f)
        val channel = if (style.tone > 0 && opacity > 0f) (255f * mix * level / opacity).toInt().coerceIn(0,255) else 0
        baseTint = Color.argb((opacity * 255).toInt(), channel, channel, channel)
        lightInk = androidx.core.graphics.ColorUtils.calculateLuminance(poster.ink) > .45
        tint.setBackgroundColor(baseTint)
        if (clip != poster.clip) {
            release()
            clip = poster.clip
            failed = false
        }
    }

    private val powerCheck = Runnable { reconcile() }
    private val boundary = object : Runnable {
        override fun run() {
            val current = player ?: return
            val range = segment ?: return
            if (seeking || dimMode) return
            try {
                val remaining = range.end - current.currentPosition
                val length = range.end - range.start
                val fade = if (length > 1500) minOf(140, length / 10) else 0
                if (remaining <= 0 && !range.full) rewind(current, range)
                else {
                    // Ease to the poster at the loop seam. Full clips retain native seamless looping.
                    if (rendered && fade > 0) {
                        val edge = minOf(remaining, length - remaining)
                        alpha = (edge.toFloat() / fade).coerceIn(.001f, 1f)
                    }
                    val wait = when {
                        remaining <= 0 -> 25
                        fade > 0 && (remaining <= fade || length - remaining <= fade) -> minOf(24, remaining)
                        else -> (remaining - fade).coerceIn(1, 800)
                    }
                    postDelayed(this, wait.toLong())
                }
            } catch (_: IllegalStateException) { fail(current) }
        }
    }

    private fun rewind(current: MediaPlayer, range: VideoSegment) {
        if (seeking) return
        seeking = true
        removeCallbacks(boundary)
        if (current.isPlaying) current.pause()
        if (Build.VERSION.SDK_INT >= 26) current.seekTo(range.start.toLong(), MediaPlayer.SEEK_CLOSEST)
        else current.seekTo(range.start)
    }

    private fun release() {
        removeCallbacks(boundary)
        removeCallbacks(powerCheck)
        removeCallbacks(resume)
        dimMode = false
        taps = 0
        alpha = .001f
        rendered = false
        seeking = false
        segment = null
        val old = player
        player = null
        old?.release()
        outputSurface?.release()
        outputSurface = null
        if (old != null) motion = VideoMotion()
    }

    private fun fail(current: MediaPlayer) {
        if (current !== player) return
        failed = true
        release()
    }

    private fun reconcile() {
        removeCallbacks(powerCheck)
        val source = clip
        if (!active || failed || source == null || !isAttachedToWindow || !isShown ||
            !isHardwareAccelerated || windowVisibility != VISIBLE || !texture.isAvailable) {
            release()
            return
        }
        val power = context.getSystemService(PowerManager::class.java)
        if (!power.isInteractive || power.isPowerSaveMode || ScenePower.constrained(context) ||
            MotionSpec.reduceMotion(context)) {
            release()
            postDelayed(powerCheck, 3000L)
            return
        }
        postDelayed(powerCheck, 1500L)
        if (player != null) return
        val output = texture.surfaceTexture ?: return
        val current = runCatching { MediaPlayer() }.getOrNull() ?: return
        player = current
        try {
            current.setOnErrorListener { mp, _, _ -> fail(mp); true }
            current.setOnVideoSizeChangedListener { mp, w, h ->
                if (mp === player) fit(w, h)
            }
            current.setOnInfoListener { mp, what, _ ->
                if (mp === player && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    rendered = true
                    alpha = 1f
                }
                false
            }
            current.setOnCompletionListener { mp ->
                if (mp === player) segment?.let { rewind(mp, it) }
            }
            current.setOnSeekCompleteListener { mp ->
                if (mp === player && seeking) {
                    seeking = false
                    mp.start()
                    post(boundary)
                }
            }
            current.setOnPreparedListener { mp ->
                if (mp === player) {
                    if (mp.duration <= 0 || mp.videoWidth <= 0) fail(mp)
                    else {
                        val range = VideoSegment(source.videoStartMs, source.videoEndMs, mp.duration)
                        segment = range
                        fit(mp.videoWidth, mp.videoHeight)
                        mp.setVolume(0f, 0f)
                        mp.isLooping = range.full
                        if (range.start > 0) rewind(mp, range)
                        else {
                            mp.start()
                            post(boundary)
                        }
                    }
                }
            }
            val surface = Surface(output)
            outputSurface = surface
            current.setSurface(surface)
            java.io.FileInputStream(source.srcFilePath).use { current.setDataSource(it.fd) }
            current.prepareAsync()
        } catch (_: Exception) { fail(current) }
    }

    private fun fit(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || width <= 0 || height <= 0) return
        baseW = w
        baseH = h
        val scale = max(width.toFloat() / w, height.toFloat() / h) * 1.055f
        texture.setTransform(transform.apply {
            setScale(w * scale / width, h * scale / height, width / 2f, height / 2f)
            postTranslate(motion.x * width, motion.y * height)
        })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit(baseW, baseH)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) reconcile() else release()
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = reconcile()
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        player?.let { if (segment != null) fit(it.videoWidth, it.videoHeight) }
    }
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        release()
        return true
    }
    private fun sampleMotion() {
        if (Build.VERSION.SDK_INT < 28 || readingFrame || seeking || dimMode) return
        val source = outputSurface ?: return
        val delivery = handler ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now < sampleAfter || now - lastTap < 500L) return
        sampleAfter = now + 110L
        readingFrame = true
        try {
            android.view.PixelCopy.request(source, sampleFrame, { status ->
                readingFrame = false
                if (source === outputSurface && status == android.view.PixelCopy.SUCCESS) {
                    sampleFrame.getPixels(pixels, 0, VideoMotion.W, 0, 0, VideoMotion.W, VideoMotion.H)
                    motion.sample(pixels)
                    fit(baseW, baseH)
                    val glare = if (lightInk) motion.luminance else 255f - motion.luminance
                    val veil = ((glare - 115f) * .55f).toInt().coerceIn(0, 72)
                    val shield = if (lightInk) Color.BLACK else Color.WHITE
                    tint.setBackgroundColor(androidx.core.graphics.ColorUtils.compositeColors(
                        androidx.core.graphics.ColorUtils.setAlphaComponent(shield, veil), baseTint))
                } else sampleAfter = now + 3000L
            }, delivery)
        } catch (_: IllegalArgumentException) {
            readingFrame = false
            sampleAfter = now + 3000L
        }
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (rendered) sampleMotion()
        if (!rendered && player != null && segment != null && !seeking) {
            rendered = true
            alpha = 1f
        }
    }
}
