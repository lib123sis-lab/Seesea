// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

/** A partial echo does not acknowledge the full keyboard preview. */
internal object PendingSpelling {
    // The initial IME snapshot has an empty name until the native engine starts.
    // Only the live 26-key layout can vouch for a spelling during that interval.
    fun acceptsKeys(engine: String, fullPinyin: Boolean) = when (engine) {
        "" -> fullPinyin
        "pinyin", "shuangpin" -> true
        else -> false
    }

    // Completing sendLetters releases the queue before the UI consumes its
    // last panel. A status replay during that interval is not an acknowledgement.
    fun awaitingPanel(
        engine: String, fullPinyin: Boolean, typed: String, raw: String,
        cursor: Int, erasedFrom: String, live: Boolean
    ): Boolean {
        if (!live || !fullPinyin || (engine.isNotEmpty() && engine != "pinyin") ||
            typed.isEmpty() || erasedFrom.isNotEmpty()) return false
        val prefix = if (raw.isEmpty()) "" else seed(raw, cursor) ?: return false
        return behind(typed, prefix)
    }

    // While the engine catches up with a burst, it can still echo characters
    // erased by a virtual backspace. Never defer an unrelated composition.
    fun behind(typed: String, native: String, erasedFrom: String = ""): Boolean =
        typed.isNotEmpty() && native != typed &&
            (typed.startsWith(native) || erasedFrom.startsWith(native))

    // An empty spelling normally means no preview. Only an explicit final
    // virtual delete in this editor may hold back echoes of its erased run.
    fun awaitingDeletion(deletingLast: Boolean, native: String, erasedFrom: String) =
        deletingLast && native.isNotEmpty() && erasedFrom.startsWith(native)

    // Never seed a new preview from the old panel while the last deletion is in flight.
    fun seed(raw: String?, cursor: Int): String? {
        if (raw.isNullOrEmpty() || cursor in 0 until raw.length ||
            raw.any { it !in 'a'..'z' && it != ' ' }) return null
        return raw.replace(" ", "").takeIf { it.length in 1..48 }
    }

    // An unsent suffix has no native backspace callback. Only an exact, unselected
    // spelling at the caret can be restored from the panel we already have.
    fun restoredPanel(remaining: String, raw: String, cursor: Int): Boolean =
        remaining.isNotEmpty() && remaining == seed(raw, cursor)

    // A press can outlive the prefix echo. Only the same full reading at the end
    // of a native composition can take over once the local preview disappears.
    fun selectionCode(typed: String, deleting: Boolean, raw: String?, cursor: Int): String = when {
        deleting -> ""
        typed.isNotEmpty() -> typed
        else -> seed(raw, cursor).orEmpty()
    }

    fun erasedSource(typed: String, previous: String): String =
        if (previous.startsWith(typed)) previous else typed

    /** A slow engine may still be acknowledging erases from a previous burst.
     * Keep only this preview's recent sources, never arbitrary input history. */
    class EraseEchoes {
        private val prior = ArrayDeque<String>(3)

        fun replace(previous: String, next: String) {
            if (previous.isEmpty() || previous == next || prior.lastOrNull() == previous) return
            if (prior.size == 3) prior.removeFirst()
            prior.addLast(previous)
        }

        fun stale(native: String, current: String): Boolean =
            native.isNotEmpty() && native != current && prior.any { it.startsWith(native) }

        fun clear() = prior.clear()
    }

    /** A delete burst advances in the opposite direction to a new spelling.
     * UI and client callbacks may repeat a panel. Neither repeats nor a late
     * longer prefix count as progress, so they cannot keep a preview alive. */
    class Progress {
        private var shortest = 0
        private var longest = 0

        fun reset(visible: Int = 0) {
            shortest = 0
            longest = visible
        }

        fun onErase(previous: String, source: String, remaining: Int) {
            if (source != previous) shortest = source.length
            longest = minOf(longest, remaining)
        }

        fun advanced(native: String, erased: String, typed: String): Boolean {
            if (shortest > 0 && erased.startsWith(native)) {
                if (native.length >= shortest) return false
                shortest = native.length
                return true
            }
            if (native.length <= longest || !typed.startsWith(native)) return false
            longest = native.length
            return true
        }
    }
}
