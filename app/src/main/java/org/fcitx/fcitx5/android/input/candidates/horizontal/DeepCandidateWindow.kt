package org.fcitx.fcitx5.android.input.candidates.horizontal

/** Guards bounded reads against results from a previous candidate event. */
internal class DeepCandidateWindow {
    data class Request(val generation: Long, val offset: Int, val limit: Int) {
        fun indexAt(position: Int): Int {
            require(position in 0 until limit)
            return offset + position
        }
    }

    private var generation = 0L
    fun reset() { generation++ }
    fun requestAt(offset: Int): Request = Request(generation, offset.coerceIn(0, Int.MAX_VALUE - 16), 16)
    fun accept(request: Request, resultSize: Int): Boolean =
        request.generation == generation && resultSize in 0..request.limit
}
