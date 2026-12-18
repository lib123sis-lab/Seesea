package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.picker.PickerCategoryPaging
import org.junit.Assert.*
import org.junit.Test

class PickerCategoryPagingTest {
    @Test fun kaomojiIsTextNotSingleEmojiGlyph() {
        val text = listOf("(｡･ω･｡)ﾉ♡", "(≧∇≦)/")
        val pages = PickerCategoryPaging.pages(text, 1, false) { false }
        assertEquals(text, pages.flatten())
    }
    @Test fun emptyFilteredCategoryKeepsItsOwnPage() {
        val first = PickerCategoryPaging.pages(listOf("unsupported"), 20, true) { false }
        val people = PickerCategoryPaging.pages(listOf("👋"), 20, true) { true }
        assertEquals(listOf(emptyList<String>()), first)
        assertEquals(listOf(listOf("👋")), people)
        assertEquals(1, first.size) // Clicking this category must not enter the next category.
    }
    @Test fun filteringAndPaginationPreserveSupportedOrder() {
        assertEquals(listOf(listOf("a", "c"), listOf("d")),
            PickerCategoryPaging.pages(listOf("a", "b", "c", "d"), 2, true) { it != "b" })
    }
}
