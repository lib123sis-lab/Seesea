package org.fcitx.fcitx5.android.input.preedit

import android.view.KeyEvent

/**
 * v5.1 A2/A3 helper: replays a finished/active pinyin composition into the engine by
 * synthesising letter key events. Used when a feature has to restore a composition it could
 * not keep alive (e.g. the calculator commit) or when a focused syllable segment in the 26-key
 * expanded window is replaced and the remaining reading must be recomputed by the engine.
 */
internal class PreeditReplayer(private val sink: (keyCode: Int) -> Unit) {

    fun replay(text: String) {
        text.forEach { ch ->
            val code = keyCodeOf(ch)
            if (code != KeyEvent.KEYCODE_UNKNOWN) sink(code)
        }
    }

    companion object {
        fun keyCodeOf(ch: Char): Int =
            KeyEvent.keyCodeFromString(ch.uppercaseChar().toString())
    }
}

/**
 * Keeps the split state for the 26-key "expand and edit one syllable" flow: the segment list,
 * the focused segment, and the letter replacement that must be applied to the focused segment.
 */
internal class PreeditSegmentController(
    private val splitter: (String) -> List<IntRange> = { PreeditSegmentEditor.splitWithDictionary(it) },
) {

    private var preedit: String = ""

    var segments: List<IntRange> = emptyList()
        private set

    var focusedIndex: Int = -1
        private set

    // The unedited engine grid contains choices from the start of the composition.
    // Preserve a manual selection on repeated emissions within the same opening.
    fun updateGrid(text: String) = update(text, caret = 0)

    fun update(newPreedit: String, caret: Int = newPreedit.length) {
        // The expanded-window offset stream re-publishes the same composition on every frame.
        // Recomputing the focus from the caret there would yank the user's segment selection
        // back to the last syllable right after they tapped another one, so an unchanged
        // preedit keeps the current focus.
        if (newPreedit == preedit) return
        preedit = newPreedit
        segments = splitter(newPreedit)
        focusedIndex = PreeditSegmentEditor.focusedIndex(segments, caret)
    }

    fun select(index: Int): Boolean {
        if (index !in segments.indices) return false
        focusedIndex = index
        return true
    }

    /** @return the new preedit to feed back to the engine, or null when nothing can change. */
    fun replaceFocused(letter: Char): String? {
        if (!letter.isAsciiLetter()) return null
        val replaced = PreeditSegmentEditor.replace(
            preedit, segments, focusedIndex, letter.toString()
        ) ?: return null
        update(replaced.preedit, replaced.caret)
        return replaced.preedit
    }

    fun current(): String = preedit

    private fun Char.isAsciiLetter() = (this in 'a'..'z') || (this in 'A'..'Z')
}
