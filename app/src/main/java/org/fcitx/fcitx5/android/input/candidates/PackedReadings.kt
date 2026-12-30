// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.CRC32

/** SLX1: indexed immutable slices. No per-entry String or Pair retained by the full table. */
internal class PackedReadings private constructor(private val bytes: ByteArray) {
    private fun u8(at: Int) = bytes[at].toInt() and 255
    private fun u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
    private fun int(at: Int) = u16(at) or (u16(at + 2) shl 16)
    private val syllables: Array<String>
    private val buckets: IntArray
    private val rows: IntArray
    val offsets: IntArray
    val maxBucket: Int
    val storageBytes get() = bytes.size.toLong() + 4L * (buckets.size + rows.size + offsets.size)

    init {
        require(bytes.size >= 20 && int(0) == 0x31584c53)
        val count = int(4)
        val keys = int(8)
        val entries = int(12)
        require(count in 1..1024 && keys in 1..entries && entries <= bytes.size / 6)
        require(CRC32().apply { update(bytes, 20, bytes.size - 20) }.value.toInt() == int(16))
        var at = 20
        syllables = Array(count) {
            val size = u8(at++)
            require(size in 1..8)
            String(bytes, at, size, Charsets.US_ASCII).also { at += size }
        }
        buckets = IntArray(keys)
        offsets = IntArray(keys + 1)
        rows = IntArray(entries)
        var row = 0
        var largest = 0
        for (i in buckets.indices) {
            buckets[i] = at
            offsets[i] = row
            val size = u8(at)
            val n = u16(at + 1)
            require(size in 1..96 && n in 1..(entries - row))
            largest = maxOf(largest, n)
            at += 3 + size
            repeat(n) {
                rows[row++] = at
                val chars = u8(at)
                val parts = u8(at + 1)
                require(chars > 0 && parts > 0)
                at += 2 + chars * 2
                repeat(parts) {
                    require(u16(at) < count)
                    at += 2
                }
            }
        }
        require(row == entries && at == bytes.size)
        offsets[keys] = row
        maxBucket = largest
    }

    val keys = object : AbstractList<String>() {
        override val size get() = buckets.size
        override fun get(index: Int): String {
            val at = buckets[index]
            return String(bytes, at + 3, u8(at), Charsets.US_ASCII)
        }
    }

    fun keyLength(index: Int) = u8(buckets[index])

    fun compare(index: Int, key: String, prefix: Boolean = false): Int {
        val at = buckets[index]
        val n = u8(at)
        for (i in 0 until minOf(n, key.length)) {
            val delta = u8(at + 3 + i) - key[i].code
            if (delta != 0) return delta
        }
        return if (prefix && n >= key.length) 0 else n - key.length
    }

    val words = object : AbstractList<String>() {
        override val size get() = rows.size
        override fun get(index: Int): String {
            val at = rows[index]
            return String(bytes, at + 2, 2 * u8(at), Charsets.UTF_16LE)
        }
    }

    val readings = object : AbstractList<String>() {
        override val size get() = rows.size
        override fun get(index: Int): String {
            val at = rows[index]
            val start = at + 2 + 2 * u8(at)
            return buildString {
                repeat(u8(at + 1)) {
                    if (it > 0) append('\'')
                    append(syllables[u16(start + 2 * it)])
                }
            }
        }
    }

    // Compare the existing syllable slices before allocating a word or a joined
    // reading for a digit collision. Never consult the lazy reverse index here.
    fun matchesSpelling(index: Int, code: String): Boolean {
        val row = rows[index]
        val start = row + 2 + 2 * u8(row)
        var at = 0
        for (part in 0 until u8(row + 1)) {
            val text = syllables[u16(start + part * 2)]
            if (!code.startsWith(text, at)) return false
            at += text.length
        }
        return at == code.length
    }

    fun wordHash(index: Int): Int {
        val at = rows[index]
        var hash = 0
        for (i in 0 until u8(at)) hash = 31 * hash + u16(at + 2 + 2 * i)
        return hash
    }

    fun sameWord(index: Int, word: String): Boolean {
        val at = rows[index]
        if (u8(at) != word.length) return false
        for (i in word.indices) if (u16(at + 2 + 2 * i) != word[i].code) return false
        return true
    }

    fun sameWord(a: Int, b: Int): Boolean {
        val x = rows[a]
        val y = rows[b]
        if (u8(x) != u8(y)) return false
        for (i in 2 until 2 + 2 * u8(x)) if (bytes[x + i] != bytes[y + i]) return false
        return true
    }

    companion object {
        fun read(input: InputStream, size: Int = input.available()): PackedReadings {
            require(size in 20..(32 * 1024 * 1024))
            val data = ByteArray(size)
            DataInputStream(input).readFully(data)
            require(input.read() == -1)
            return PackedReadings(data)
        }
    }
}
