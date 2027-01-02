// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Parcelable
import android.util.Base64
import android.util.LruCache
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

@Serializable @Parcelize
data class ImportedKey(val code: String, val x: Int, val width: Int) : Parcelable

/** Visible row edges in thousandths of the source keyboard panel. */
@Serializable @Parcelize
data class ImportedBand(val top: Int, val bottom: Int) : Parcelable

/** Optional geometry for the other orientation. Artwork stays shared to bound the parcel size. */
@Serializable @Parcelize
data class ImportedGeometry(
    val rows: List<List<ImportedKey>> = emptyList(),
    val bands: List<ImportedBand> = emptyList(),
    val nine: List<List<ImportedKey>> = emptyList(),
    val nineBands: List<ImportedBand> = emptyList()
) : Parcelable {
    init {
        require(rows.size <= 7 && bands.size <= 7 && nine.size <= 3 && nineBands.size <= 3)
        require(rows.all { it.size <= 18 } && nine.all { it.size <= 3 })
        require((rows + nine).all { row -> row.all { k ->
            k.code.length <= 16 && k.x in 0..999 && k.width in 1..1000-k.x
        } })
        require((bands + nineBands).all { it.top in 0..999 && it.bottom in it.top + 1..1000 })
    }
}

/** Portable theme-local data, including the normal and pressed artwork shared by multiple keys. */
@Serializable @Parcelize
data class ImportedLayout(
    val rows: List<List<ImportedKey>> = emptyList(),
    val tiles: List<String> = emptyList(),
    val faces: Map<String, Int> = emptyMap(),
    val bar: String? = null,
    val tools: List<String> = emptyList(),
    val barColor: Int? = null,
    val bands: List<ImportedBand> = emptyList(),
    val nine: List<List<ImportedKey>> = emptyList(),
    val nineBands: List<ImportedBand> = emptyList(),
    val landscape: Boolean = false,
    val alternate: ImportedGeometry? = null
) : Parcelable {
    fun geometry(wide: Boolean): ImportedGeometry {
        val other = alternate?.takeIf { wide != landscape }
        val letters = other?.takeIf { it.rows.isNotEmpty() }
        val grid = other?.takeIf { it.nine.isNotEmpty() }
        return ImportedGeometry(letters?.rows ?: rows, letters?.bands ?: bands,
            grid?.nine ?: nine, grid?.nineBands ?: nineBands)
    }

    init {
        ImportedGeometry(rows, bands, nine, nineBands)
        require(bands.isEmpty() || (bands.size == rows.size && bands.all {
            it.top in 0..999 && it.bottom in it.top + 1..1000
        }))
        require(tiles.size <= 96 && faces.size <= 256 && tools.size <= 32)
        require(tiles.sumOf { it.length.toLong() } + (bar?.length ?: 0) <= 196608)
        require(faces.all { it.key.length <= 24 && it.value in tiles.indices } && tools.all { it.length <= 40 })
    }
}

fun Theme.importedLayout(): ImportedLayout? =
    ((if (this is Theme.Runtime) source else this) as? Theme.Custom)?.imported

internal object SkinBitmaps {
    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount + key.length * 2
    }

    fun decode(data: String): Bitmap? {
        cache.get(data)?.let { return it }
        if (data.length > 196608) return null
        val bytes = try { Base64.decode(data, Base64.NO_WRAP) } catch (_: IllegalArgumentException) { return null }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..768 || bounds.outHeight !in 1..256) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { cache.put(data, it) }
    }
}
