// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

/**
 * Drain a bounded run on the native thread, without waiting for a second key.
 * Edits, focus changes and other engine operations are strict barriers.
 */
internal class QueuedLetters<T> {
    /** A claimed prefix may already own the editor's inline span. A tap can
     * cancel its unclaimed suffix only at that span's end. */
    internal companion object {
        fun atTypingEnd(start: Int, end: Int, composingEnd: Int?, inline: String, pending: String): Boolean {
            if (start < 0 || start != end || pending.isEmpty()) return false
            if (composingEnd == null) return start == 0
            if (start != composingEnd || inline.isEmpty() || inline.length > 96) return false
            var n = 0
            for (c in inline) {
                if (c == ' ') continue
                if (c !in 'a'..'z' || pending.getOrNull(n++) != c) return false
            }
            return n in 1 until pending.length
        }
    }

    internal open class Pending(val session: Long, val editor: Any)
    internal class Batch<T>(session: Long, editor: Any, val revision: Long, first: T) : Pending(session, editor) {
        val entries = ArrayList<T>(4).apply { add(first) }
        var prior: Batch<T>? = null
        var sent = 0
    }
    private var tail: Batch<T>? = null
    private val waiting = LinkedHashSet<Pending>()

    private fun remember(pending: Pending) {
        // The IME has one active editor. Superseded jobs can still complete,
        // but must no longer keep a preview alive (including a reused editor).
        val previous = waiting.firstOrNull()
        if (previous != null && (previous.session != pending.session || previous.editor !== pending.editor)) {
            waiting.clear()
        }
        waiting.add(pending)
    }

    @Synchronized
    fun waiting(session: Long, editor: Any?) =
        waiting.firstOrNull()?.let { it.session == session && it.editor === editor } == true

    // Backspace has its own native/host handling. Track its lifetime only.
    @Synchronized
    fun backspace(session: Long, editor: Any): Pending {
        tail = null
        return Pending(session, editor).also(::remember)
    }

    @Synchronized
    fun finish(batch: Pending) {
        waiting.remove(batch)
        if (batch is Batch<*>) {
            batch.entries.clear()
            batch.prior = null
        }
        if (tail === batch) tail = null
    }

    @Synchronized
    fun offer(session: Long, editor: Any, revision: Long, letter: T): Batch<T>? {
        val pending = tail
        if (pending != null && pending.session == session && pending.editor === editor &&
            pending.revision == revision && pending.sent + pending.entries.size < 8) {
            pending.entries.add(letter)
            return null
        }
        return Batch(session, editor, revision, letter).also {
            if (pending != null && pending.session == session && pending.editor === editor &&
                pending.revision == revision) it.prior = pending
            tail = it
            remember(it)
        }
    }

    @Synchronized
    fun canDispatch(batch: Batch<T>) = batch in waiting && batch.entries.isNotEmpty()

    @Synchronized
    fun take(batch: Batch<T>): T? {
        if (batch.entries.isEmpty()) return null
        batch.prior = null
        val key = batch.entries.removeAt(0)
        batch.sent++
        if (tail === batch && batch.entries.isEmpty()) tail = null
        return key
    }

    // Only an adjacent ordinary tap can undo a letter that has not crossed
    // the dispatcher boundary. The native worker owns only the key it took.
    @Synchronized
    fun erase(session: Long, editor: Any, revision: Long, matches: (T) -> Boolean): Boolean {
        val run = tail ?: return false
        if (run.session != session || run.editor !== editor ||
            run.revision != revision || !matches(run.entries.last())) return false
        run.entries.removeAt(run.entries.lastIndex)
        if (run.entries.isEmpty()) {
            tail = run.prior?.takeIf { it.entries.isNotEmpty() }
            run.prior = null
            if (run.sent == 0) waiting.remove(run)
        }
        return true
    }

    @Synchronized
    fun barrier() {
        tail = null
    }
}
