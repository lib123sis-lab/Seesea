package org.fcitx.fcitx5.android.input.candidates

/** One transient calculation for a verified, already-committed ASCII expression. */
internal class ArithmeticCommittedOffer {
    data class Snapshot(val owner: Long, val connection: Any, val movement: Long, val cursor: Int)
    data class Offer(val snapshot: Snapshot, val suffix: String, val result: String)

    private var pending: Offer? = null
    private var editEpoch = 0L
    fun inputDispatched(): Long { editEpoch++; pending = null; return editEpoch }
    fun epoch(): Long = editEpoch
    fun hasPending(): Boolean = pending != null
    fun publish(snapshot: Snapshot, before: String?, accepted: Boolean, safe: Boolean,
                composing: Boolean, collapsed: Boolean, epoch: Long = editEpoch): Offer? {
        if (epoch != editEpoch) return null
        pending = null
        if (!accepted || !safe || composing || !collapsed || snapshot.cursor < 1 || before == null ||
            before.length != minOf(snapshot.cursor, ArithmeticSuggestions.MAX_LENGTH + 2) || !before.endsWith('=')) return null
        val body = before.dropLast(1)
        var start = body.length
        while (start > 0 && body[start - 1] in "0123456789.+-*/() ") start--
        val segment = body.substring(start)
        // A cut-off run or a word directly attached to digits is not a complete expression.
        if ((start == 0 && snapshot.cursor > before.length) ||
            (start > 0 && !segment.startsWith(' '))) return null
        val expression = segment.trimStart(' ')
        if (expression.isEmpty() || expression.length > ArithmeticSuggestions.MAX_LENGTH) return null
        val result = ArithmeticSuggestions.evaluate(expression) ?: return null
        return Offer(snapshot, expression + "=", result).also { pending = it }
    }
    fun current(snapshot: Snapshot): Offer? = pending?.takeIf { same(it.snapshot, snapshot) }
    fun consume(expected: Offer, snapshot: Snapshot): Boolean {
        if (pending !== expected || !same(expected.snapshot, snapshot)) return false
        pending = null
        return true
    }
    fun discard(expected: Offer): Boolean {
        if (pending !== expected) return false
        pending = null
        return true
    }
    fun clear() { pending = null }
    private fun same(a: Snapshot, b: Snapshot) = a.owner == b.owner && a.connection === b.connection &&
        a.movement == b.movement && a.cursor == b.cursor
}

/** Process-local one-shot bridge; no expression is persisted or logged. */
internal object ArithmeticCommittedSuggestions {
    private val state = ArithmeticCommittedOffer()
    private val listenerLock = Any()
    private var listener: java.lang.ref.WeakReference<() -> Unit>? = null
    private val additionalListeners = mutableListOf<java.lang.ref.WeakReference<() -> Unit>>()
    fun setChangeListener(value: (() -> Unit)?) = synchronized(listenerLock) {
        listener = value?.let { java.lang.ref.WeakReference(it) }
    }
    fun addChangeListener(value: () -> Unit) = synchronized(listenerLock) {
        additionalListeners.removeAll { it.get() == null }
        if (additionalListeners.none { it.get() === value }) additionalListeners.add(java.lang.ref.WeakReference(value))
    }
    fun removeChangeListener(value: () -> Unit) = synchronized(listenerLock) {
        additionalListeners.removeAll { it.get() == null || it.get() === value }
    }
    private fun notifyChanged() {
        val callbacks = synchronized(listenerLock) {
            additionalListeners.removeAll { it.get() == null }
            listOfNotNull(listener?.get()) + additionalListeners.mapNotNull { it.get() }
        }
        callbacks.forEach { it() }
    }
    fun inputDispatched(): Long {
        val changed = state.hasPending()
        val epoch = state.inputDispatched()
        if (changed) notifyChanged()
        return epoch
    }
    fun epoch(): Long = state.epoch()
    fun publish(snapshot: ArithmeticCommittedOffer.Snapshot, before: String?, accepted: Boolean,
                safe: Boolean, composing: Boolean, collapsed: Boolean, epoch: Long) {
        val had = state.hasPending()
        val offer = state.publish(snapshot, before, accepted, safe, composing, collapsed, epoch)
        if (offer != null || had && !state.hasPending()) notifyChanged()
    }
    fun current(snapshot: ArithmeticCommittedOffer.Snapshot): ArithmeticCommittedOffer.Offer? = state.current(snapshot)
    fun consume(expected: ArithmeticCommittedOffer.Offer, snapshot: ArithmeticCommittedOffer.Snapshot): Boolean =
        state.consume(expected, snapshot).also { if (it) notifyChanged() }
    fun discard(expected: ArithmeticCommittedOffer.Offer): Boolean =
        state.discard(expected).also { if (it) notifyChanged() }
}

/** Restrict editor reads to ordinary text; no-learning is allowed because nothing is retained. */
internal object ArithmeticEditorPolicy {
    fun allows(type: Int?): Boolean {
        type ?: return false
        if (type and android.text.InputType.TYPE_MASK_CLASS != android.text.InputType.TYPE_CLASS_TEXT ||
            type and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0) return false
        return when (type and android.text.InputType.TYPE_MASK_VARIATION) {
            android.text.InputType.TYPE_TEXT_VARIATION_NORMAL,
            android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
            android.text.InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
            android.text.InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT -> true
            else -> false
        }
    }
}
