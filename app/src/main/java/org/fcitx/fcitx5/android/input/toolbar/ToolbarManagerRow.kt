/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.toolbar

internal sealed interface ToolbarManagerRow {
    val orderKey: String
    val hiddenKey: String
    data class Heading(val name: String, override val orderKey: String, override val hiddenKey: String) : ToolbarManagerRow
    data class Entry(
        val id: String,
        val name: String,
        override val orderKey: String,
        override val hiddenKey: String,
        val permanent: Boolean
    ) : ToolbarManagerRow
}

internal object ToolbarDrop {
    fun List<ToolbarManagerRow>.emptySection(heading: ToolbarManagerRow.Heading) =
        none { it is ToolbarManagerRow.Entry && it.orderKey == heading.orderKey && !it.permanent }

    // An empty section still has its header. Its first slot is directly below it, even
    // when the only remaining item is the fixed manager at the end of the grid.
    fun List<ToolbarManagerRow>.canDrop(from: Int, to: Int): Boolean {
        val source = getOrNull(from) as? ToolbarManagerRow.Entry ?: return false
        if (source.permanent || from == to) return false
        return when (val row = getOrNull(to)) {
            is ToolbarManagerRow.Heading -> row.orderKey != source.orderKey && emptySection(row)
            is ToolbarManagerRow.Entry -> !row.permanent
            null -> false
        }
    }

    fun MutableList<ToolbarManagerRow>.moveToolRow(from: Int, to: Int): Int {
        if (!canDrop(from, to)) return -1
        val target = this[to]
        val source = removeAt(from) as ToolbarManagerRow.Entry
        val position = when {
            source.orderKey == target.orderKey -> to
            target is ToolbarManagerRow.Heading -> indexOf(target) + 1
            else -> indexOf(target)
        }
        add(position, source.copy(orderKey = target.orderKey, hiddenKey = target.hiddenKey))
        return position
    }
}
