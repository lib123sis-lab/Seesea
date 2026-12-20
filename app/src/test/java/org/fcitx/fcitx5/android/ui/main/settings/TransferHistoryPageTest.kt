// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class TransferHistoryPageTest {
    @Test fun pagesPreserveOrderAcrossAllSupportedHistorySizes() {
        for (size in 0..80) {
            val entries = (1..size).toList()
            val first = TransferHistoryPage(entries, 0)
            assertEquals(entries.chunked(5).size, first.count)
            assertEquals(entries.take(5), first.items)
            val pages = (0 until first.count).map { TransferHistoryPage(entries, it) }
            assertEquals(entries.chunked(5), pages.map { it.items })
        }
    }

    @Test fun deletingLastEntryReturnsToPreviousPage() {
        val reduced = TransferHistoryPage((1..10).toList(), 2)
        assertEquals(1, reduced.index)
        assertEquals((6..10).toList(), reduced.items)
        assertEquals(0, TransferHistoryPage(emptyList<Int>(), 1).index)
    }
}
