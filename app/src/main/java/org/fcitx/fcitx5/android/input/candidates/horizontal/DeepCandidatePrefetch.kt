package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Main-thread one-shot bounded candidate cache; callers own scheduling and lifecycle. */
internal class DeepCandidatePrefetch<T : Any>(private val ttlMs: Long) {
    class Token internal constructor(
        val generation: Long, val event: Any, val editor: Any, val owner: Long,
        val movement: Long, val revision: Long, val offset: Int,
    )
    private data class Entry<T>(val token: Token, val value: T, val publishedAt: Long)
    private var generation = 0L
    private var entry: Entry<T>? = null

    fun begin(event: Any, editor: Any, owner: Long, movement: Long, revision: Long, offset: Int): Token {
        generation++
        entry = null
        return Token(generation, event, editor, owner, movement, revision, offset)
    }
    fun publish(token: Token, value: T, now: Long): Boolean {
        if (token.generation != generation) return false
        entry = Entry(token, value, now)
        return true
    }
    fun take(event: Any, editor: Any, owner: Long, movement: Long, revision: Long, offset: Int, now: Long): T? {
        val item = entry ?: return null
        entry = null
        val token = item.token
        return if (token.generation == generation && token.event === event && token.editor === editor &&
            token.owner == owner && token.movement == movement && token.revision == revision && token.offset == offset &&
            now - item.publishedAt in 0..ttlMs) item.value else null
    }
    fun expire(token: Token) { if (token.generation == generation) clear() }
    fun clear() { generation++; entry = null }
}
