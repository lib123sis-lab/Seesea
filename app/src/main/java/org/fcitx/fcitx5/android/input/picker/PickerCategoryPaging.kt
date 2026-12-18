/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.picker

/** Empty categories own an empty page; they never alias the following category. */
internal object PickerCategoryPaging {
    fun pages(items: List<String>, pageSize: Int, filterGlyphs: Boolean,
              supportsGlyph: (String) -> Boolean): List<List<String>> {
        require(pageSize > 0)
        val supported = if (filterGlyphs) items.filter(supportsGlyph) else items
        return supported.chunked(pageSize).ifEmpty { listOf(emptyList()) }
    }
}
