// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarDrop.canDrop
import org.fcitx.fcitx5.android.input.toolbar.ToolbarDrop.emptySection
import org.fcitx.fcitx5.android.input.toolbar.ToolbarDrop.moveToolRow
import org.fcitx.fcitx5.android.input.toolbar.ToolbarManagerRow.Entry
import org.fcitx.fcitx5.android.input.toolbar.ToolbarManagerRow.Heading
import org.junit.Assert.*
import org.junit.Test

class ToolbarManagerRowTest {
    private val main = Heading("Main", "order", "hidden")
    private val more = Heading("More", "grid-order", "grid-hidden")
    private fun item(id: String, group: Heading) =
        Entry(id, id, group.orderKey, group.hiddenKey, id == ToolbarLayout.MANAGER_ID)
    private val manager = item("manager", more)

    @Test fun firstToolReturnsFromEveryPositionToEmptyMainAndSurvivesReload() {
        val tools = ToolbarLayout.TOOLS
        for (id in tools) {
            val rows = mutableListOf<ToolbarManagerRow>(main, more)
            rows.addAll(tools.map { item(it, more) })
            rows.add(manager)
            assertTrue(rows.emptySection(main))
            assertEquals(1, rows.moveToolRow(2 + tools.indexOf(id), 0))
            assertEquals(item(id, main), rows[1])
            assertFalse(rows.emptySection(main))
            val (primary, grid) = ToolbarLayout.moveAcross(emptyList(), tools + "manager", id, "order", 0)
            val restored = ToolbarLayout.mainOrder(primary.toList(), grid.toList())
            assertEquals(listOf(id), restored)
            assertEquals((tools - id) + "manager", ToolbarLayout.gridOrder(grid.toList(), restored))
        }
    }

    @Test fun emptyGridWithOnlyFixedManagerAcceptsToolThenCanReturnIt() {
        val rows = mutableListOf<ToolbarManagerRow>(main, item("layout", main), more, manager)
        assertFalse(rows.canDrop(3, 1))
        assertFalse(rows.canDrop(1, 3))
        assertEquals(2, rows.moveToolRow(1, 2))
        assertEquals(listOf(main, more, item("layout", more), manager), rows)
        assertEquals(1, rows.moveToolRow(2, 0))
        assertEquals(listOf(main, item("layout", main), more, manager), rows)
    }

    @Test fun reorderAfterCrossingPreservesCorrectVisibilityKey() {
        val rows = mutableListOf<ToolbarManagerRow>(main, item("layout", main), more, item("voice", more), manager)
        assertFalse(rows.canDrop(-1, 0))
        assertFalse(rows.canDrop(3, 0))
        assertEquals(1, rows.moveToolRow(3, 1))
        assertEquals(2, rows.moveToolRow(1, 2))
        assertEquals(listOf(main, item("layout", main), item("voice", main), more, manager), rows)
    }
}
