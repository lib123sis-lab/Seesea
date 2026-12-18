/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The binary reader is exercised with a tiny in-test encoder so the tests do not depend on
 * the 3 MB asset. The encoder mirrors `tools/pack_t9_all.mjs` (v1, uncompressed sections).
 */
class NineKeyAllBinaryTest {

    @Test
    fun rejectsUnsupportedVersion() {
        val bytes = encode(mapOf("22" to listOf("阿")), version = 4)
        assertNull(NineKeyAllBinary.parse(bytes))
    }

    @Test
    fun rejectsBrokenContainers() {
        val bytes = encode(mapOf("22" to listOf("阿")))
        val brokenMagic = bytes.copyOf()
        brokenMagic[0] = 'X'.code.toByte()
        assertNull(NineKeyAllBinary.parse(brokenMagic))
        assertNull(NineKeyAllBinary.parse(bytes.copyOf(bytes.size - 2)))
        assertNull(NineKeyAllBinary.parse(ByteArray(8)))
    }

    @Test
    fun undecodableBucketFallsBackToWholeTable() {
        val corrupt = ByteArray(32) { 0x7F }
        val source = MapBinarySource(corrupt)
        val index = binaryIndex(
            total = corrupt.size,
            buckets = listOf(Triple("22", 0, corrupt.size)),
        )
        val fallback = NineKeyAll.parse(sequenceOf("224=阿爸"))
        val table = NineKeyAll.forBinaryShards(index, source, capacity = 1) { fallback }
        val out = ArrayList<String>()
        assertEquals(1, table.appendPrefix("22", out))
        assertEquals(listOf("阿爸"), out)
    }


    private fun binaryIndex(total: Int, buckets: List<Triple<String, Int, Int>>): NineKeyAllIndex {
        val lines = sequenceOf(
            "#t9-all-idx v2",
            "file=t9-all.t9a",
            "bytes=$total",
            "sha256=00",
        ) + buckets.asSequence().map { (prefix, offset, length) ->
            "bucket=$prefix offset=$offset length=$length lines=1"
        }
        return NineKeyAllIndex.parse(lines)!!
    }

    private class MapBinarySource(private val buckets: Map<String, ByteArray>) :
        NineKeyAllBinaryShardSource {
        constructor(vararg buckets: ByteArray) : this(
            buckets.mapIndexed { index, bytes ->
                (if (index == 0) "22" else "24") to bytes
            }.toMap()
        )

        override fun bytes(offset: Long, length: Int): ByteArray {
            val all = ByteArrayOutputStream()
            for (bytes in buckets.values) all.write(bytes)
            val joined = all.toByteArray()
            val start = offset.toInt()
            if (start < 0 || start + length > joined.size) return ByteArray(0)
            return joined.copyOfRange(start, start + length)
        }
    }

    private fun encode(
        entries: Map<String, List<String>>,
        version: Int = 1,
        weights: Boolean = false,
    ): ByteArray {
        val sorted = entries.toSortedMap()
        val words = sorted.values.flatten()
        val chars = words.flatMap { word -> word.map { it.code } }.distinct().sorted()
        require(chars.size <= 0xFFFF)
        require(words.all { it.length in 1..(if (version >= 2) 8 else 4) })
        val charBits = if (chars.size <= 1) 1 else 32 - Integer.numberOfLeadingZeros(chars.size - 1)
        val indexOf = HashMap<Int, Int>().also { map ->
            chars.forEachIndexed { index, code -> map[code] = index }
        }

        val keySection = ByteArrayOutputStream()
        var previousKey = ""
        var previousFirst = 0
        var firstWord = 0
        for ((key, list) in sorted) {
            var common = 0
            while (common < previousKey.length && common < key.length && previousKey[common] == key[common]) {
                common++
            }
            val suffix = key.substring(common)
            keySection.write(common)
            keySection.write(suffix.length)
            var position = 0
            while (position < suffix.length) {
                val high = suffix[position] - '0'
                val low = if (position + 1 < suffix.length) suffix[position + 1] - '0' else 0
                keySection.write((high shl 4) or low)
                position += 2
            }
            writeVarint(keySection, firstWord - previousFirst)
            keySection.write(list.size)
            previousKey = key
            previousFirst = firstWord
            firstWord += list.size
        }

        val pool = ByteArrayOutputStream()
        pool.write(charBits)
        writeU16(pool, chars.size)
        for (code in chars) writeU32(pool, code)
        val bits = BitWriter()
        for (word in words) bits.write(word.length - 1, if (version >= 2) 3 else 2)
        bits.align()
        for (word in words) {
            for (ch in word) bits.write(indexOf[ch.code]!!, charBits)
        }
        bits.align()
        pool.write(bits.toByteArray())
        if (weights) {
            for (index in words.indices) writeU16(pool, 60000 + index)
        }

        val keyBytes = keySection.toByteArray()
        val poolBytes = pool.toByteArray()
        val header = ByteArrayOutputStream().apply {
            write("T9A1".toByteArray(Charsets.US_ASCII))
            writeU16(this, version)
            writeU16(this, if (weights) 8 else 0)
            writeU32(this, sorted.size)
            writeU32(this, words.size)
            writeU32(this, keyBytes.size)
            writeU32(this, poolBytes.size)
            writeU32(this, keyBytes.size)
            writeU32(this, poolBytes.size)
        }
        return header.toByteArray() + keyBytes + poolBytes
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream()
        private var accumulator = 0
        private var bits = 0

        fun write(value: Int, width: Int) {
            for (shift in width - 1 downTo 0) {
                accumulator = (accumulator shl 1) or ((value ushr shift) and 1)
                bits++
                if (bits == 8) {
                    out.write(accumulator)
                    accumulator = 0
                    bits = 0
                }
            }
        }

        fun align() {
            if (bits == 0) return
            accumulator = accumulator shl (8 - bits)
            out.write(accumulator)
            accumulator = 0
            bits = 0
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var remaining = value
        while (remaining >= 0x80) {
            out.write((remaining and 0x7F) or 0x80)
            remaining = remaining ushr 7
        }
        out.write(remaining)
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }
}
