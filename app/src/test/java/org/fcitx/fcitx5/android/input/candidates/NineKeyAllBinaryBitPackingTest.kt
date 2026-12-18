/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NineKeyAllBinaryBitPackingTest {
    @Test
    fun packedWidthsVersionsAndCorruptStreams() {
        for (version in 1..3) for (bits in 1..21) for (weighted in listOf(false, true)) {
            val length = if (version == 1) 4 else if (version == 2) 8 else 16
            val data = container(version, bits, length, weighted)
            val table = NineKeyAllBinary.parse(data)
            assertNotNull("version=$version bits=$bits weights=$weighted", table)
            val words = mutableListOf<String>()
            table!!.appendPrefix("22", words, 1)
            assertEquals(listOf("😀".repeat(length)), words)

            val badId = data.copyOf()
            badId[32 + 5 + 8] = 0x80.toByte()
            assertNull(NineKeyAllBinary.parse(badId))

            if (!weighted) {
                val truncated = data.copyOf(data.size - 1)
                val header = ByteBuffer.wrap(truncated).order(ByteOrder.LITTLE_ENDIAN)
                val poolSize = header.getInt(20) - 1
                header.putInt(20, poolSize)
                header.putInt(28, poolSize)
                assertNull(NineKeyAllBinary.parse(truncated))
            }
        }
    }

    private fun container(version: Int, bits: Int, length: Int, weights: Boolean): ByteArray {
        val key = byteArrayOf(0, 2, 0x22, 0, 1)
        val lengthBits = if (version >= 3) 4 else if (version == 2) 3 else 2
        val charBytes = (bits * length + 7) / 8
        val pool = ByteBuffer.allocate(8 + charBytes + if (weights) 2 else 0).order(ByteOrder.LITTLE_ENDIAN)
        pool.put(bits.toByte())
        pool.putShort(1)
        pool.putInt(0x1f600)
        pool.put(((length - 1) shl (8 - lengthBits)).toByte())
        repeat(charBytes) { pool.put(0) }
        if (weights) pool.putShort(123)
        val result = ByteBuffer.allocate(32 + key.size + pool.capacity()).order(ByteOrder.LITTLE_ENDIAN)
        result.put("T9A1".toByteArray(Charsets.US_ASCII))
        result.putShort(version.toShort())
        result.putShort(if (weights) 8 else 0)
        result.putInt(1); result.putInt(1)
        result.putInt(key.size); result.putInt(pool.capacity())
        result.putInt(key.size); result.putInt(pool.capacity())
        result.put(key); result.put(pool.array())
        return result.array()
    }
}
