// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/** Fallback for equal-confidence multi-character hypotheses absent from the main LM. */
internal class InkPairs(input: java.io.InputStream) {
    private val keys = java.io.DataInputStream(input.buffered()).use { stream ->
        require(stream.readInt() == 0x49505031)
        val count = stream.readInt()
        require(count in 1..100_000)
        val sorted = IntArray(count) { stream.readInt() xor Int.MIN_VALUE }
        require(stream.read() == -1)
        require((1 until count).all { sorted[it - 1] < sorted[it] })
        sorted
    }

    fun support(left: String, right: String): Double {
        if (left.length != 1 || right.length != 1) return 0.0
        val key = (left[0].code shl 16) or right[0].code
        return if (keys.binarySearch(key xor Int.MIN_VALUE) >= 0) 0.001 else 0.0
    }
}
