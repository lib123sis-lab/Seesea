// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeFeatureArt
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import java.io.File

/** A non-interactive, scrollable heading. Only the active photograph is decoded. */
internal class HomeMasthead(context: Context, private val host: MainFragment) : PreferenceCategory(context) {
    init {
        layoutResource = R.layout.home_masthead
        isIconSpaceReserved = false
        setShouldDisableView(false)
    }

    private var loading: Job? = null
    private var current: Bitmap? = null
    private var source: String? = null

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        bindCover(holder.itemView, false)
    }

    fun bindCover(root: View, side: Boolean) {
        val theme = ThemeManager.activeTheme
        val character = ThemeManager.isCharacter(theme)
        val builtin = theme as? Theme.Builtin
        val file = (theme as? Theme.Custom)?.backgroundImage?.croppedFilePath
        val asset = builtin?.backgroundAsset
        val photo = asset != null || file != null
        val space = asset != null && ThemeManager.UniverseThemes.any { it.name == theme.name }
        val wideSpace = space && (theme.name == "Halley" || ThemeManager.ZodiacThemes.any { it.name == theme.name })
        val tablet = context.resources.configuration.let { minOf(it.screenWidthDp, it.screenHeightDp) >= 560 }
        val surface = context.getColor(R.color.settings_background)
        val density = context.resources.displayMetrics.density
        if (tablet && !side) {
            root.layoutParams = root.layoutParams.apply {
                height = (minOf(240, context.resources.configuration.screenHeightDp / 5) * density).toInt()
            }
        }
        val accent = SettingsPalette.menuAccent(context)
        val backdrop = if (space) Color.BLACK else surface
        val white = space || theme.name in setOf("Everest", "Sanxia", "Hutiaoxia") ||
            ColorUtils.calculateLuminance(surface) < .4
        val ink = if (white) Color.WHITE else context.getColor(R.color.settings_text)
        val shade = if (white && ColorUtils.calculateLuminance(backdrop) > .4) Color.BLACK else backdrop
        root.findViewById<TextView>(R.id.home_wordmark).setTextColor(ink)
        val scrim = root.findViewById<View>(R.id.home_title_scrim)
        val horizontal = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(
            ColorUtils.setAlphaComponent(shade, 240), ColorUtils.setAlphaComponent(shade, 211),
            ColorUtils.setAlphaComponent(shade, 175), ColorUtils.setAlphaComponent(shade, 48),
            ColorUtils.setAlphaComponent(shade, 0)
        ))
        val fade = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
            ColorUtils.setAlphaComponent(surface, 0), ColorUtils.setAlphaComponent(surface, 0),
            ColorUtils.setAlphaComponent(surface, 0), ColorUtils.setAlphaComponent(surface, 0),
            ColorUtils.setAlphaComponent(surface, 28), ColorUtils.setAlphaComponent(surface, 126),
            ColorUtils.setAlphaComponent(surface, 225), surface
        ))
        scrim.background = LayerDrawable(arrayOf(horizontal, fade))
        root.background = when {
            space -> GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.BLACK, ColorUtils.blendARGB(Color.BLACK, accent, .35f)))
            !builtin?.gradientColors.isNullOrEmpty() -> builtin!!.backgroundDrawable()
            else -> GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(surface, ColorUtils.blendARGB(surface, accent, .35f)))
        }
        val image = root.findViewById<ImageView>(R.id.home_photo)
        if (side) {
            root.clipToOutline = true
            root.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 30 * density)
                }
            }
            val wordmark = root.findViewById<TextView>(R.id.home_wordmark)
            wordmark.layoutParams = android.widget.FrameLayout.LayoutParams(-1, -2).apply {
                setMargins((26*density).toInt(), (22*density).toInt(), (16*density).toInt(), 0)
            }
            val label = TextView(context).apply {
                text = org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeLabels.of(context, theme)
                textSize = 16f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ink)
            }
            (root as android.widget.FrameLayout).addView(label, android.widget.FrameLayout.LayoutParams(-1, -2))
            wordmark.addOnLayoutChangeListener { _, l, _, _, bottom, _, _, _, _ ->
                label.x = l.toFloat()
                label.y = bottom + 4 * density
                label.setPadding(0, 0, l * 2, 0)
            }
            val tone = if (white) Color.BLACK else surface
            scrim.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ColorUtils.setAlphaComponent(tone, 249), ColorUtils.setAlphaComponent(tone, 213),
                    ColorUtils.setAlphaComponent(tone, 36), Color.TRANSPARENT, Color.TRANSPARENT))
            if (character) {
                scrim.background = null
                root.setBackgroundColor(surface)
            } else if (space && !wideSpace) {
                root.setBackgroundColor(Color.BLACK)
            }
            if (!photo && !character) {
                image.scaleType = ImageView.ScaleType.FIT_CENTER
                image.layoutParams = android.widget.FrameLayout.LayoutParams((156 * density).toInt(),
                    (156 * density).toInt(), android.view.Gravity.CENTER).apply { topMargin = (44 * density).toInt() }
                image.setImageResource(R.drawable.ic_seesea_foreground_art)
            }
        }
        loading?.cancel()
        val identity = asset ?: file ?: theme.name
        if (source != identity) {
            current = null
            if (photo || character || !side) image.setImageDrawable(null)
            source = identity
        }
        if (!photo && !character) return
        if (tablet && current == null) {
            // The artwork can be late or a custom photo may have been deleted.
            image.scaleType = ImageView.ScaleType.CENTER_INSIDE
            image.setImageResource(if (theme.name == "Saturn") R.drawable.settings_saturn
                else R.drawable.ic_seesea_foreground_art)
        }
        fun drawCover() {
            val width = image.width
            val height = image.height
            if (width <= 0 || height <= 0 || host.view == null) return
            loading = host.viewLifecycleOwner.lifecycleScope.launch {
                val warm = (host.activity as? MainActivity)?.takeIf { it.presetName == theme.name }?.presetArt
                val bitmap = current ?: warm?.await() ?: withContext(Dispatchers.IO) {
                    if (character) ThemeFeatureArt.load(context.resources, theme.name)
                    else if (wideSpace && asset != null)
                        org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop.previewBitmap(asset)
                    else loadCover(context, asset, file, width.coerceAtMost(1280))
                } ?: return@launch
                current = bitmap
                val crop = HomeLayout.crop(theme.name)
                val placement = if (side) HomeLayout.artwork(theme.name, width, height, bitmap.width, bitmap.height,
                    character, space && !wideSpace) else null
                val scale = placement?.scale ?: if (character) {
                    minOf(width * .42f / bitmap.width, height * 1.6f / bitmap.height)
                } else if (wideSpace) {
                    maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                } else if (space) {
                    minOf(width * (if (theme.name == "Saturn") .72f else .88f) / bitmap.width,
                        height * (if (theme.name == "Saturn") 1.1f else 2.35f) / bitmap.height)
                } else {
                    maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height) * crop.zoom
                }
                val x = when {
                    character -> width * .74f - bitmap.width * scale / 2
                    wideSpace -> (width - bitmap.width * scale) / 2
                    space -> maxOf(width * .36f, width * .78f - bitmap.width * scale / 2)
                    else -> (width - bitmap.width * scale) * crop.x
                }
                val y = when {
                    character -> height * .035f
                    wideSpace -> (height - bitmap.height * scale) / 2
                    !space -> (height - bitmap.height * scale) * crop.y
                    theme.name == "Saturn" -> (height - bitmap.height * scale) * .45f
                    else -> 0f
                }
                image.scaleType = ImageView.ScaleType.MATRIX
                image.setImageBitmap(bitmap)
                image.imageMatrix = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(placement?.left ?: x, placement?.top ?: y)
                }
            }
        }
        image.doOnLayout { drawCover() }
        if (side) image.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (oldR > oldL && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                loading?.cancel()
                drawCover()
            }
        }
    }
}

internal fun loadCover(context: Context, asset: String?, path: String?, target: Int): Bitmap? {
    fun stream() = if (asset != null) context.assets.open(asset) else File(requireNotNull(path)).inputStream()
    return try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream().use { BitmapFactory.decodeStream(it, null, options) }
        options.inSampleSize = HomeLayout.sample(options.outWidth, options.outHeight, target)
        options.inJustDecodeBounds = false
        stream().use { BitmapFactory.decodeStream(it, null, options) }
    } catch (_: java.io.IOException) {
        null // A custom background may have been removed while this page was opening.
    }
}
