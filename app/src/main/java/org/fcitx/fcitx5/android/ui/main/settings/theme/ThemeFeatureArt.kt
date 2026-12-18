/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.util.LruCache
import org.json.JSONObject
import timber.log.Timber

/**
 * Full-body artwork for the Seesea character card at the top of the theme gallery
 * (PDF §17 p.27).
 *
 * The artwork comes from the same `theme/v057/scenes` atlases the real keyboard mascot draws from,
 * so the card shows the actual character (ears, tail and feet included) instead of a cropped
 * portrait. Each atlas is a still sheet; only the `standing` frame is extracted, cached and then
 * fitted with `FitCenter` by the card so nothing is cut off.
 */
internal object ThemeFeatureArt {
    fun trim() = cache.evictAll()

    /** `family` indexes match the `theme/v057/scenes` atlas order used by the mascot renderer. */
    private val families = mapOf(
        "南看海" to 1,
    )

    private const val ART = "penguin"

    private val cache = LruCache<String, Bitmap>(3)

    fun familyOf(themeName: String): Int? =
        families.keys.firstOrNull { themeName.startsWith(it) }?.let(families::getValue)

    fun load(resources: Resources, themeName: String): Bitmap? {
        val family = familyOf(themeName) ?: return null
        cache.get(ART)?.let { return it }
        val bitmap = try {
            decodeStanding(resources, family)
        } catch (t: Throwable) {
            Timber.w(t, "Could not decode character artwork for $themeName")
            null
        }
        if (bitmap != null) cache.put(ART, bitmap)
        return bitmap
    }

    private fun decodeStanding(resources: Resources, family: Int): Bitmap? {
        val assets = resources.assets
        val base = "theme/v057/scenes/${ART}"
        val meta = assets.open("$base.json").bufferedReader().use { JSONObject(it.readText()) }
        val source = assets.open("$base.webp").use { BitmapFactory.decodeStream(it) } ?: return null
        val scaleX = source.width.toFloat() / meta.getInt("width")
        val scaleY = source.height.toFloat() / meta.getInt("height")
        val frames = meta.getJSONArray("frames")
        var standing: Rect? = null
        for (i in 0 until frames.length()) {
            val frame = frames.getJSONObject(i)
            if (!frame.getString("pose").equals("standing", true)) continue
            val r = frame.getJSONArray("rect")
            standing = Rect(
                (r.getInt(0) * scaleX).toInt(),
                (r.getInt(1) * scaleY).toInt(),
                (r.getInt(2) * scaleX).toInt(),
                (r.getInt(3) * scaleY).toInt()
            )
        }
        val rect = standing ?: return null
        rect.intersect(0, 0, source.width, source.height)
        if (rect.isEmpty) return null
        val crop = Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
        if (crop !== source) source.recycle()
        return crop
    }
}
