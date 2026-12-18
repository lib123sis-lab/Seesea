package org.fcitx.fcitx5.android.input.candidates.horizontal

/** A popup belongs to one engine event, editor and displayed slice. */
internal class DeepMenuGate(
    private val event: Any, private val connection: Any, private val owner: Long,
    private val movement: Long, private val revision: Long, private val offset: Int, private val page: Int,
) {
    fun current(event: Any?, connection: Any?, owner: Long, movement: Long, revision: Long, offset: Int, page: Int) =
        this.event === event && this.connection === connection && this.owner == owner &&
            this.movement == movement && this.revision == revision && this.offset == offset && this.page == page
}
