/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.lexicon.ninekey

import java.util.zip.Inflater

/**
 * Reader for the compact `t9-all.t9a` container (v1/v2, see
 * `docs/development-v058/t9-all-binary-format.md`).
 *
 * The text table `t9-all.txt` stays the source of truth and the fallback: this reader only
 * removes the ASCII overhead and the per-line split cost when the binary asset ships. The
 * binary key section is sorted, so a bucket range decoded here is byte-for-byte equivalent to
 * [NineKeyAll.parse] over the same lines: sorted keys, `offsets[i]` = first word index of key
 * `i`, and `offsets[keyCount] = wordCount`.
 *
 * Any malformed input throws inside [decode] and [parse] returns null; callers treat null as
 * "binary asset unusable" and keep the text table.
 */
internal object NineKeyBucketDecoder {

    private const val MAGIC = "T9A1"
    private const val VERSION_MIN = 1
    private const val VERSION_MAX = 3
    private const val HEADER_SIZE = 32
    private const val FLAG_KEYS_DEFLATED = 1
    private const val FLAG_POOL_DEFLATED = 1 shl 1
    private const val FLAG_PINYIN = 1 shl 2
    private const val FLAG_WEIGHTS = 1 shl 3

    /** Upper bound that keeps a corrupt `charBits` from allocating wildly. */
    private const val MAX_CHAR_BITS = 21

    internal data class Decoded(
        val keys: NineKeyAllKeys.Compact,
        val offsets: IntArray,
        val pool: WordPool,
    )

    private fun fail(stage: Int): Nothing = throw IllegalStateException("t9a decode failed at stage $stage")

    internal fun decode(bytes: ByteArray): Decoded? {
        if (bytes.size < HEADER_SIZE) fail(1)
        if (String(bytes, 0, 4, Charsets.US_ASCII) != MAGIC) fail(2)
        val version = u16(bytes, 4)
        if (version !in VERSION_MIN..VERSION_MAX) fail(3)
        val flags = u16(bytes, 6)
        if (flags and FLAG_PINYIN != 0) fail(4)
        val keyCount = i32(bytes, 8)
        val wordCount = i32(bytes, 12)
        val keyStored = i32(bytes, 16)
        val poolStored = i32(bytes, 20)
        val keyRaw = i32(bytes, 24)
        val poolRaw = i32(bytes, 28)
        if (keyCount <= 0 || wordCount <= 0) fail(5)
        if (keyStored <= 0 || poolStored <= 0 || keyRaw <= 0 || poolRaw <= 0) fail(6)
        var position = HEADER_SIZE
        if (position.toLong() + keyStored + poolStored != bytes.size.toLong()) fail(7)
        val sample = G63DictProbe.current()
        val sectionsStart = sample?.stamp()
        val keySection = readSection(
            bytes, position, keyStored, keyRaw, flags and FLAG_KEYS_DEFLATED != 0
        ) ?: fail(8)
        position += keyStored
        val poolSection = readSection(
            bytes, position, poolStored, poolRaw, flags and FLAG_POOL_DEFLATED != 0
        ) ?: fail(9)
        sample?.stop(G63DictProbe.SECTION, sectionsStart)

        val keysStart = sample?.stamp()
        if (keyCount > keySection.size / 5) fail(10)
        var digits = ByteArray(keySection.size)
        val keyStarts = IntArray(keyCount + 1)
        val offsets = IntArray(keyCount + 1)
        val cursor = Cursor(keySection)
        var digit = 0
        var previousFirst = 0
        for (index in 0 until keyCount) {
            val common = cursor.u8()
            val suffixLength = cursor.u8()
            val previousStart = if (index == 0) 0 else keyStarts[index - 1]
            val previousLength = digit - previousStart
            if (common > previousLength || suffixLength <= 0) fail(10)
            keyStarts[index] = digit
            val end = Math.addExact(digit, common + suffixLength)
            if (end > digits.size) {
                digits = digits.copyOf(maxOf(end, Math.addExact(digits.size, digits.size / 2)))
            }
            if (common > 0) System.arraycopy(digits, previousStart, digits, digit, common)
            digit += common
            var remaining = suffixLength
            while (remaining > 0) {
                val packed = cursor.u8()
                val high = (packed ushr 4) and 0xF
                if (high !in 2..9) fail(11)
                digits[digit++] = ('0'.code + high).toByte()
                remaining--
                if (remaining > 0) {
                    val low = packed and 0xF
                    if (low !in 2..9) fail(12)
                    digits[digit++] = ('0'.code + low).toByte()
                    remaining--
                }
            }
            val firstWord = previousFirst + cursor.varint()
            val count = cursor.u8()
            if (count <= 0 || firstWord < 0 || firstWord > wordCount - count) fail(13)
            offsets[index] = firstWord
            previousFirst = firstWord
        }
        keyStarts[keyCount] = digit
        val keys = NineKeyAllKeys.Compact(digits, keyStarts)
        offsets[keyCount] = wordCount
        for (index in 0 until keyCount) {
            if (offsets[index + 1] - offsets[index] <= 0) fail(14)
        }
        sample?.stop(G63DictProbe.KEYS, keysStart)

        val poolStart = sample?.stamp()
        val pool = Cursor(poolSection)
        val charBits = pool.u8()
        if (charBits !in 1..MAX_CHAR_BITS) fail(15)
        val charCount = pool.u16()
        if (charCount <= 0) fail(16)
        val chars = IntArray(charCount) { pool.i32() }
        val bits = ByteBitReader(poolSection, pool.position * 8)
        // Reuse the length table for UTF-16 offsets as each word is decoded.
        val starts = IntArray(wordCount + 1)
        var codePoints = 0
        for (index in 0 until wordCount) {
            val length = bits.read(if (version >= 3) 4 else if (version == 2) 3 else 2) + 1
            starts[index] = length
            codePoints = Math.addExact(codePoints, length)
        }
        bits.alignToByte()
        var utf16 = CharArray(codePoints)
        var out = 0
        var expanded = false
        for (index in 0 until wordCount) {
            val length = starts[index]
            starts[index] = out
            repeat(length) {
                val id = bits.read(charBits)
                if (id < 0 || id >= charCount) fail(17)
                val point = chars[id]
                if (point in 0..0xFFFF) {
                    utf16[out++] = point.toChar()
                } else {
                    require(Character.isSupplementaryCodePoint(point))
                    if (!expanded) {
                        utf16 = utf16.copyOf(Math.multiplyExact(codePoints, 2))
                        expanded = true
                    }
                    utf16[out++] = Character.highSurrogate(point)
                    utf16[out++] = Character.lowSurrogate(point)
                }
            }
        }
        starts[wordCount] = out
        if (flags and FLAG_WEIGHTS != 0) {
            val consumed = bits.bytePosition
            if (poolSection.size - consumed < wordCount * 2) fail(18)
        }
        val result = Decoded(keys, offsets, WordPool(utf16, starts))
        sample?.stop(G63DictProbe.POOL, poolStart)
        return result
    }

    internal class WordPool(private val chars: CharArray, private val starts: IntArray) {
        operator fun get(index: Int): String =
            String(chars, starts[index], starts[index + 1] - starts[index])

        fun approximateBytes(): Long = 48L + 2L * chars.size + 4L * starts.size
    }

    private fun readSection(
        bytes: ByteArray,
        offset: Int,
        stored: Int,
        raw: Int,
        deflated: Boolean,
    ): ByteArray? {
        if (offset < 0 || stored <= 0 || offset + stored > bytes.size) fail(19)
        if (!deflated) {
            if (stored != raw) fail(20)
            return bytes.copyOfRange(offset, offset + stored)
        }
        val inflater = Inflater(true)
        try {
            inflater.setInput(bytes, offset, stored)
            val out = ByteArray(raw)
            var read = 0
            while (read < raw) {
                val step = inflater.inflate(out, read, raw - read)
                if (step == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary() || inflater.finished()) break
                } else {
                    read += step
                }
            }
            if (read != raw) fail(21)
            return out
        } finally {
            inflater.end()
        }
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun i32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private class Cursor(val data: ByteArray, var position: Int = 0) {
        fun u8(): Int {
            require(position < data.size) { "truncated binary table" }
            return data[position++].toInt() and 0xFF
        }

        fun u16(): Int = u8() or (u8() shl 8)

        fun i32(): Int = u8() or (u8() shl 8) or (u8() shl 16) or (u8() shl 24)

        fun varint(): Int {
            var value = 0
            var shift = 0
            while (true) {
                val byte = u8()
                value = value or ((byte and 0x7F) shl shift)
                if (byte and 0x80 == 0) break
                shift += 7
                require(shift <= 35) { "varint too long" }
            }
            return value
        }
    }

    /** MSB-first bit reader; the pool writes its bit streams byte-aligned. */
    private class ByteBitReader(private val data: ByteArray, private var bit: Int) {
        fun read(width: Int): Int {
            var value = 0
            var remaining = width
            while (remaining > 0) {
                val index = bit ushr 3
                require(index < data.size) { "truncated bit stream" }
                val withinByte = bit and 7
                val take = minOf(8 - withinByte, remaining)
                val byte = data[index].toInt() and 0xFF
                val chunk = (byte ushr (8 - withinByte - take)) and ((1 shl take) - 1)
                value = (value shl take) or chunk
                bit += take
                remaining -= take
            }
            return value
        }

        val bytePosition: Int
            get() = (bit + 7) / 8

        fun alignToByte() {
            bit = ((bit + 7) / 8) * 8
        }
    }
}
