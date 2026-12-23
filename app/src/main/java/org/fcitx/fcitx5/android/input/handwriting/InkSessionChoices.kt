// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/** UI thread only. Remember repeated explicit choices, never ink, text strings or files. */
internal class InkSessionChoices {
    private class Correction(val target: Char, var count: Int)
    private val corrections = linkedMapOf<Char, Correction>()
    private var session = -1L
    private var lastEdit = -1L
    private var previous = ""

    private fun sync(id: Long, allowed: Boolean): Boolean {
        if (!allowed || id != session) {
            corrections.clear()
            previous = ""
            session = id
        }
        return allowed
    }

    fun context(id: Long, edit: Long, allowed: Boolean): String =
        if (sync(id, allowed) && edit == lastEdit) previous else ""

    fun selected(id: Long, edit: Long, allowed: Boolean, leader: String?, choice: String) {
        if (!sync(id, allowed)) return
        lastEdit = edit
        previous = choice.takeLast(1).filter { it.code in 0x4e00..0x9fff }
        val key = leader?.singleOrNull() ?: return
        val target = choice.singleOrNull() ?: return
        if (key.code !in 0x4e00..0x9fff || previous.isEmpty()) return
        val old = corrections.remove(key)
        if (key == target) return
        if (corrections.size >= 16) corrections.remove(corrections.keys.first())
        corrections[key] = if (old?.target == target) old.apply { count = 2 } else Correction(target, 1)
    }

    // Do not change what space/enter commits, or inject a missing character.
    fun <T> order(id: Long, allowed: Boolean, items: List<T>, label: (T) -> String): List<T> {
        if (!sync(id, allowed) || items.size < 3) return items
        val key = label(items.first()).singleOrNull() ?: return items
        val hint = corrections[key]?.takeIf { it.count >= 2 } ?: return items
        val index = items.indexOfFirst { label(it).singleOrNull() == hint.target }
        if (index !in 2..7) return items
        return items.toMutableList().apply { add(1, removeAt(index)) }
    }
}
