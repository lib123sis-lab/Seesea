// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.errorRuntime
import org.fcitx.fcitx5.android.utils.appContext
import android.content.res.Configuration
import java.io.File
import java.util.UUID

internal object SkinConversion {
    private fun bounds(file: File): Pair<Int, Int>? {
        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, info)
        return if (info.outWidth > 0 && info.outHeight > 0) info.outWidth to info.outHeight else null
    }

    private fun picture(style: SkinReader.Style): Bitmap? {
        val file = style.picture ?: return null
        val (w, h) = bounds(file) ?: errorRuntime(R.string.exception_theme_cropped_image)
        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
        while (maxOf(w,h) / options.inSampleSize > 2560 || w.toLong()*h / options.inSampleSize / options.inSampleSize > 3000000L)
            options.inSampleSize *= 2
        val image = BitmapFactory.decodeFile(file.path, options)
            ?: errorRuntime(R.string.exception_theme_cropped_image)
        val tile = style.tile ?: return image
        val (x, y, width, height) = tile.map { it / options.inSampleSize }
        if (width <= 0 || height <= 0 || x !in 0..image.width-width || y !in 0..image.height-height)
            return image
        val cropped = Bitmap.createBitmap(image, x, y, width, height)
        if (cropped !== image) image.recycle()
        return cropped
    }

    private fun estimate(image: Bitmap, base: Int): Int {
        var red = 0
        var green = 0
        var blue = 0
        for (i in 0..7) for (j in 0..7) {
            val pixel = ColorUtils.compositeColors(image.getPixel(image.width*i/8, image.height*j/8), base)
            red += Color.red(pixel)
            green += Color.green(pixel)
            blue += Color.blue(pixel)
        }
        return Color.rgb(red/64, green/64, blue/64)
    }

    private fun layout(board: SkinReader.Board, landscape: Boolean, other: ImportedGeometry?): ImportedLayout? {
        if (board == SkinReader.Board() && other == null) return null
        val indices = mutableMapOf<SkinReader.Art, Int?>()
        val tiles = mutableListOf<String>()
        val faces = mutableMapOf<String,Int>()
        var remaining = 196608
        fun encode(art: SkinReader.Art, bar: Boolean): String? {
            val size = bounds(art.file) ?: return null
            if (size.first.toLong()*size.second > 8388608L) return null
            val source = picture(SkinReader.Style("", art.file, art.tile)) ?: return null
            try {
                val ratio = minOf(1.0, (if (bar) 720.0 else 160.0)/source.width, 160.0/source.height)
                val small = Bitmap.createScaledBitmap(source, maxOf(1,(source.width*ratio).toInt()),
                    maxOf(1,(source.height*ratio).toInt()), true)
                try {
                    val stream = java.io.ByteArrayOutputStream()
                    if (!small.compress(Bitmap.CompressFormat.PNG, 100, stream)) return null
                    val data = android.util.Base64.encodeToString(stream.toByteArray(), android.util.Base64.NO_WRAP)
                    if (data.length > remaining || data.length > if (bar) 80000 else 50000) return null
                    remaining -= data.length
                    return data
                } finally { if (small !== source) small.recycle() }
            } finally { source.recycle() }
        }
        val bar = board.bar?.let { encode(it, true) }
        for ((name, face) in board.faces) {
            if (face !in indices) {
                if (indices.size >= 96 || remaining < 128) continue
                indices[face] = runCatching { encode(face, false) }.getOrNull()?.let { tiles.add(it); tiles.lastIndex }
            }
            indices[face]?.let { faces[name] = it }
        }
        return ImportedLayout(board.rows, tiles, faces, bar, board.tools, board.barColor, board.bands,
            board.nine, board.nineBands, landscape, other)
    }

    fun convert(root: File, label: String, save: (Theme.Custom, List<File>) -> Unit): Int {
        val resources = appContext.resources
        val config = resources.configuration
        val target = SkinReader.Target(resources.displayMetrics.widthPixels,
            config.orientation == Configuration.ORIENTATION_LANDSCAPE, config.smallestScreenWidthDp >= 600,
            (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)
        val reader = SkinReader(root, label, target)
        val style = reader.read(::bounds) ?: errorRuntime(R.string.theme_import_unsupported)
        val image = if (style.picture?.let(::bounds) != null) picture(style) else null
        try {
            val base = style.background ?: Color.WHITE
            val surface = image?.let { estimate(it, base) } ?: base
            val dark = ColorUtils.calculateLuminance(surface) < 0.34
            val preset = if (dark) ThemePreset.MaterialDark else ThemePreset.MaterialLight
            val theme = preset.deriveCustomNoBackground(UUID.randomUUID().toString())
            val accent = style.accent ?: theme.accentKeyBackgroundColor
            val ink = style.ink?.takeIf { ColorUtils.calculateContrast(it, surface) >= 3 } ?: theme.keyTextColor
            val alternate = reader.alternateGeometry()?.takeUnless { it == style.board.geometry() }
            val imported = layout(style.board, target.landscape, alternate)
            val decorative = imported != null && (imported.bar != null || imported.faces.isNotEmpty() ||
                imported.barColor != null || imported.rows.isNotEmpty() || imported.nine.isNotEmpty() || alternate != null)
            if (image == null && style.background == null && !decorative) errorRuntime(R.string.theme_import_unsupported)
            val media = mutableListOf<File>()
            val background = image?.let {
                val preview = File.createTempFile("skin-", ".png", root)
                preview.outputStream().buffered().use { output ->
                    check(it.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
                media.add(preview)
                Theme.Custom.CustomBackground(preview.name, preview.name, brightness = 100, cropRect = null)
            }
            save(theme.copy(
                displayName = style.title.ifBlank { null }, backgroundImage = background,
                keyboardColor = surface, barColor = imported?.barColor ?: surface, backgroundColor = surface,
                imported = imported,
                keyTextColor = ink, candidateTextColor = style.board.barInk ?: ink, accentKeyBackgroundColor = accent,
                accentKeyTextColor = if (ColorUtils.calculateLuminance(accent) > .179) Color.BLACK else Color.WHITE,
                genericActiveBackgroundColor = accent
            ), media)
            return if (!decorative && style.background == null && style.ink == null && style.accent == null)
                R.string.theme_import_picture else R.string.theme_import_partial
        } finally {
            image?.recycle()
        }
    }
}
