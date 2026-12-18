package org.fcitx.fcitx5.android.input.candidates

/** Checks the editor state around a read before excluding the active composing span. */
internal object EnglishHabitContext {
    private const val CONTEXT_LIMIT = 64
    private const val COMPOSITION_LIMIT = 256

    data class Snapshot(
        val connection: Any?, val session: Long, val editGeneration: Long,
        val preeditGeneration: Long, val preeditActive: Boolean,
        val selectionStart: Int, val selectionEnd: Int,
        val compositionStart: Int, val compositionEnd: Int, val composition: String?
    )

    fun read(snapshot: () -> Snapshot, readBefore: (Any, Int) -> CharSequence?): String? =
        readBounded(snapshot, readBefore, CONTEXT_LIMIT, allowPreviewOnly = false)

    fun readBounded(
        snapshot: () -> Snapshot,
        readBefore: (Any, Int) -> CharSequence?,
        maxContext: Int,
        allowPreviewOnly: Boolean,
    ): String? {
        val before = snapshot()
        val connection = before.connection ?: return null
        val composition = before.composition
        val requested = if (composition == null) {
            if (allowPreviewOnly) {
                if (before.selectionStart < 0 || before.selectionStart != before.selectionEnd) return null
                minOf(maxContext, before.selectionStart)
            } else {
                if (before.preeditActive) return null
                maxContext
            }
        } else {
            if (!before.preeditActive || composition.isEmpty() || composition.length > COMPOSITION_LIMIT ||
                before.compositionStart < 0 || before.compositionEnd < before.compositionStart ||
                before.compositionEnd - before.compositionStart != composition.length ||
                before.selectionStart != before.selectionEnd || before.selectionStart != before.compositionEnd
            ) return null
            minOf(maxContext, before.compositionStart) + composition.length
        }
        val text = readBefore(connection, requested)?.toString() ?: return null
        val after = snapshot()
        if (connection !== after.connection || before.copy(connection = null) != after.copy(connection = null)) return null
        if (composition == null) return text.takeIf { !allowPreviewOnly || it.length == requested }
        if (text.length != requested || !text.endsWith(composition)) return null
        return text.dropLast(composition.length)
    }
}
