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

/** The character card and keyboard use the same full-body standing frame. */
internal object ThemeFeatureArt {
    fun trim() = cache.evictAll()

    private const val ART = "penguin"

    private val cache = LruCache<String, Bitmap>(3)

    fun card(resources: Resources, dark: Boolean): Bitmap? {
        val pose = if (dark) "resting" else "welcome"
        cache.get(pose)?.let { return it }
        val image = try {
            resources.assets.open("theme/ext/v1/nankanhai/poses/$pose.webp").use { BitmapFactory.decodeStream(it) }
        } catch (_: java.io.IOException) { null }
        if (image != null) cache.put(pose, image)
        return image
    }

    fun familyOf(themeName: String): Int? = if (themeName.startsWith("南看海")) 1 else null

    fun cached(themeName: String): Bitmap? = if (familyOf(themeName) != null) cache.get(ART) else null

    fun load(resources: Resources, themeName: String): Bitmap? {
        if (familyOf(themeName) == null) return null
        cache.get(ART)?.let { return it }
        val bitmap = try {
            decodeStanding(resources)
        } catch (t: Throwable) {
            Timber.w(t, "Could not decode character artwork for $themeName")
            null
        }
        if (bitmap != null) cache.put(ART, bitmap)
        return bitmap
    }

    private fun decodeStanding(resources: Resources): Bitmap? {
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
