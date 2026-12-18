/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.view.View
import org.fcitx.fcitx5.android.data.theme.KeyboardAppearance
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import timber.log.Timber

/** Gallery tiles use palette geometry. Photo and character assets retain the full key renderer. */
internal object ThemeKeyboardThumbnail {
    fun trim() = cache.evictAll()

    /** Reference keyboard width; a phone keyboard is roughly 360dp wide. */
    private const val REFERENCE_WIDTH_DP = 360f

    /** Guards against enormous bitmaps on very wide tiles. */
    private const val MAX_REFERENCE_WIDTH = 1600

    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // Layout used to construct every visible TextKeyboard synchronously. Keep real views
    // on the UI thread, but allow the gallery to paint and process touches between misses.
    private val queue = linkedMapOf<android.widget.ImageView, () -> Unit>()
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

    fun cancel(view: android.widget.ImageView) {
        queue.remove(view)
        val id = org.fcitx.fcitx5.android.R.id.thumbnail_request
        (view.getTag(id) as? View.OnAttachStateChangeListener)?.let(view::removeOnAttachStateChangeListener)
        view.setTag(id, null)
    }

    fun bind(view: android.widget.ImageView, theme: Theme, width: Int, height: Int) {
        cancel(view)
        if (width <= 0 || height <= 0) return
        val ctx = view.context
        val appearance = KeyboardAppearance.capture(ctx, theme, ThemeManager.prefs.keyBorder.getValue())
        val key = "${appearance.border}:${appearance.radius}:${appearance.theme.name}#${appearance.theme.hashCode()}@${width}x$height:${appearance.style.hashCode()}"
        val cached = cache.get(key)
        view.setImageBitmap(cached)
        if (cached != null) return
        if (appearance.theme !is Theme.Custom && !ThemeManager.isCharacter(appearance.theme)) {
            val bitmap = drawTile(ctx, appearance, width, height)
            cache.put(key, bitmap)
            view.setImageBitmap(bitmap)
            return
        }
        val request = object : View.OnAttachStateChangeListener {
            override fun onViewDetachedFromWindow(v: View) { queue.remove(view) }
            override fun onViewAttachedToWindow(v: View) {
                queue[view] = {
                    view.removeOnAttachStateChangeListener(this)
                    view.setTag(org.fcitx.fcitx5.android.R.id.thumbnail_request, null)
                    val bitmap = cache.get(key) ?: try {
                        renderUncached(ctx, appearance, width, height).also { cache.put(key, it) }
                    } catch (e: RuntimeException) {
                        Timber.w(e, "Could not render thumbnail for ${theme.name}")
                        null
                    }
                    view.setImageBitmap(bitmap)
                }
                pump()
            }
        }
        view.setTag(org.fcitx.fcitx5.android.R.id.thumbnail_request, request)
        view.addOnAttachStateChangeListener(request)
        if (view.isAttachedToWindow) request.onViewAttachedToWindow(view)
    }

    private fun drawTile(ctx: Context, appearance: KeyboardAppearance, width: Int, height: Int): Bitmap {
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val (theme, style, border) = appearance
        appearance.backdrop(ctx).apply {
            setBounds(0, 0, width, height)
            draw(canvas)
        }
        val unit = width / 10f
        val row = height / 4f
        val radius = unit * (if (style.roundness > 0) .24f * style.roundness
            else appearance.radius) / 36f
        val brush = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = minOf(unit * .55f, row * .48f)
        }
        val baseline = -(brush.ascent() + brush.descent()) * .5f
        fun key(x: Float, y: Int, w: Float, label: String, cap: Int, ink: Int) {
            val surface = style.keyColor(cap, ink)
            if (border || w > 1f) {
                brush.color = surface
                brush.alpha = brush.alpha * style.opacity / 100
                canvas.drawRoundRect((x + .06f) * unit, (y + .08f) * row,
                    (x + w - .06f) * unit, (y + .92f) * row, radius, radius, brush)
            }
            brush.color = style.readableInk(ink, surface, theme.keyboardColor)
            canvas.drawText(label, (x + w * .5f) * unit, (y + .5f) * row + baseline, brush)
        }
        fun special(x: Float, y: Int, w: Float, label: String) =
            key(x, y, w, label, theme.altKeyBackgroundColor, theme.altKeyTextColor)
        for ((y, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex()) {
            letters.forEachIndexed { index, c ->
                key(index + (10 - letters.length) * .5f, y, 1f, c.toString(), theme.keyBackgroundColor, theme.keyTextColor)
            }
        }
        special(0f, 2, 1.5f, "⇧")
        special(8.5f, 2, 1.5f, "⌫")
        special(0f, 3, 1.5f, "123")
        special(1.5f, 3, 1f, ",")
        special(2.5f, 3, 1f, "◎")
        key(3.5f, 3, 4f, "", theme.spaceBarColor, theme.keyTextColor)
        special(7.5f, 3, 1f, ".")
        key(8.5f, 3, 1.5f, "↵", theme.accentKeyBackgroundColor, theme.accentKeyTextColor)
        return result
    }

    private fun renderUncached(ctx: Context, appearance: KeyboardAppearance, width: Int, height: Int): Bitmap {
        val theme = appearance.theme
        val density = ctx.resources.displayMetrics.density
        val referenceWidth = maxOf(width, (REFERENCE_WIDTH_DP * density).toInt())
            .coerceAtMost(MAX_REFERENCE_WIDTH)
        // Keep the tile's aspect ratio so the downscale stays uniform and nothing is stretched.
        val referenceHeight = (referenceWidth.toFloat() * height / width).toInt().coerceAtLeast(1)

        val keyboard = TextKeyboard(ctx, theme)
        // Mirror the live keyboard lifecycle: TextKeyboard starts with the uppercase labels from
        // its KeyDef table and only lowercases them in onAttach(). Without this call the gallery
        // tile shows "Q W E R" while the preview dialog and the real keyboard show "q w e r", i.e.
        // the thumbnail is no longer a faithful rendering of the theme that will be applied.
        keyboard.onAttach()
        keyboard.measure(
            View.MeasureSpec.makeMeasureSpec(referenceWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(referenceHeight, View.MeasureSpec.EXACTLY)
        )
        keyboard.layout(0, 0, keyboard.measuredWidth, keyboard.measuredHeight)

        val full = Bitmap.createBitmap(referenceWidth, referenceHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(full)
        appearance.backdrop(ctx).apply {
            setBounds(0, 0, referenceWidth, referenceHeight)
            draw(canvas)
        }
        keyboard.draw(canvas)

        if (referenceWidth == width && referenceHeight == height) return full
        val scaled = Bitmap.createScaledBitmap(full, width, height, true)
        if (scaled !== full) full.recycle()
        return scaled
    }
}
