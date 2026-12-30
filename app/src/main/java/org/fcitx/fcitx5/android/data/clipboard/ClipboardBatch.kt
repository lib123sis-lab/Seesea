// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

/** Keep contiguous text in one card. Only a successfully staged image separates two runs. */
internal object ClipboardBatch {
    const val IMAGE_LIMIT = 8

    data class Item<out U>(val text: String?, val uri: U?)
    sealed interface Part {
        data class Text(val text: String) : Part
        data class Image(val key: String) : Part
    }

    fun <U> needsImages(items: List<Item<U>>): Boolean =
        items.any { it.uri != null } && (items.size > 1 || !items.first().text.isNullOrEmpty())

    /** Each URI is opened at most once. Different URIs with identical image bytes share one card. */
    fun <U : Any> parts(
        items: List<Item<U>>,
        imageLimit: Int = IMAGE_LIMIT,
        stage: (U) -> String?
    ): List<Part> = buildList {
        val seen = HashSet<U>()
        val images = HashSet<String>()
        val pending = ArrayList<String>()
        fun flush() {
            if (pending.isEmpty()) return
            add(Part.Text(pending.joinToString("\n")))
            pending.clear()
        }
        for (item in items) {
            item.text?.takeIf(String::isNotEmpty)?.let(pending::add)
            val uri = item.uri ?: continue
            if (images.size >= imageLimit || !seen.add(uri)) continue
            val key = stage(uri) ?: continue
            if (images.add(key)) {
                flush()
                add(Part.Image(key))
            }
        }
        flush()
    }

    // The existing database and file cache are both displayed newest first in millisecond units.
    fun timestamp(copiedAt: Long, index: Int) = (copiedAt - index).coerceAtLeast(0L)
}
