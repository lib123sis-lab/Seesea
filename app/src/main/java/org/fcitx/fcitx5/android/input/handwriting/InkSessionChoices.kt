// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.input.handwriting.offline.InkCodePoints
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex

/** UI thread only. Remember repeated explicit choices, never ink, text strings or files. */
internal class InkSessionChoices {
    private class Correction(val target: Int, var count: Int)
    private val corrections = linkedMapOf<Int, Correction>()
    private var session = -1L
    private var lastEdit = -1L
    private var previous = ""

    private fun glyph(text: String): Int? = text.takeIf { it.codePointCount(0, it.length) == 1 }
        ?.codePointAt(0)?.takeIf { InkCodePoints.isHan(it) }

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
        previous = handwritingLastGlyph(choice).takeIf { glyph(it) != null }.orEmpty()
        val key = leader?.let(::glyph) ?: return
        val target = glyph(choice) ?: return
        val old = corrections.remove(key)
        if (key == target) return
        if (corrections.size >= 16) corrections.remove(corrections.keys.first())
        corrections[key] = if (old?.target == target) old.apply { count = 2 } else Correction(target, 1)
    }

    // Reorder existing hypotheses only. Never introduce a dictionary word into unrelated ink.
    fun <T> order(id: Long, allowed: Boolean, items: List<T>, label: (T) -> String): List<T> {
        if (!sync(id, allowed) || items.size < 2) return items
        val key = glyph(label(items.first()))
        val hint = key?.let { corrections[it] }
        val index = if (hint == null) -1 else items.indexOfFirst { glyph(label(it)) == hint.target }
        if (index > 0 && hint != null) {
            val destination = if (hint.count >= 2) 0 else 1
            if (index == destination) return items
            return items.toMutableList().apply { add(destination, removeAt(index)) }
        }
        val dictionary = UserShortcutIndex.current
        val personal = items.indexOfFirst {
            val word = label(it)
            dictionary.containsInkWord(word) || previous.isNotEmpty() && dictionary.containsInkWord(previous + word)
        }
        return if (personal > 1) items.toMutableList().apply { add(1, removeAt(personal)) } else items
    }
}
