// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** One-based row IDs. Zero is the open-addressing sentinel. */
internal class ReadingSlots(rows: Int) {
    val size = rows + rows / 2 + 1
    private val wide = if (rows > 0xffffff) IntArray(size) else null
    private val packed = if (wide == null) ByteArray(size * 3) else null
    val bytes get() = packed?.size?.toLong() ?: 4L * size

    operator fun get(slot: Int): Int {
        val data = packed ?: return wide!![slot]
        val offset = slot * 3
        return (data[offset].toInt() and 255) or
            ((data[offset + 1].toInt() and 255) shl 8) or
            ((data[offset + 2].toInt() and 255) shl 16)
    }

    operator fun set(slot: Int, id: Int) {
        if (packed == null) {
            wide!![slot] = id
            return
        }
        require(id in 0..0xffffff)
        val offset = slot * 3
        packed[offset] = id.toByte()
        packed[offset + 1] = (id ushr 8).toByte()
        packed[offset + 2] = (id ushr 16).toByte()
    }
}
