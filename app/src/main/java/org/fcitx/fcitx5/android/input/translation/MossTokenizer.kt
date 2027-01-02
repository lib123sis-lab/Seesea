// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue

/** Deterministic SentencePiece BPE for the bundled MOSS-TTS-Nano vocabulary. */
internal class MossTokenizer(file: File) {
    private val pieces = HashMap<String, Int>(22000)
    private val userSymbols = ArrayList<String>()
    private val bytes = IntArray(256) { -1 }
    private val normalizer: CharacterMap

    init {
        val model = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var count = 0
        var map: CharacterMap? = null
        var bpe = false
        var byteFallback = false
        model.fields { tag, value ->
            when (tag) {
                10 -> readPiece(model, value, count++)
                18 -> model.fields(value) { field, flag ->
                    when (field) {
                        24 -> bpe = flag == 2
                        192 -> require(flag == 0) // no whitespace suffix
                        280 -> byteFallback = flag == 1
                    }
                }
                26 -> model.fields(value) { field, data ->
                    when (field) {
                        18 -> map = CharacterMap(model, data)
                        24, 32, 40 -> require(data == 1) // dummy prefix, collapse and escape spaces
                    }
                }
            }
        }
        require(bpe && byteFallback && count == 16384 && bytes.all { it >= 0 })
        userSymbols.sortByDescending { it.length }
        normalizer = requireNotNull(map)
    }

    private fun readPiece(model: ByteBuffer, end: Int, id: Int) {
        var type = 1
        var text = ""
        var score = 0f
        model.fields(end) { tag, value ->
            when (tag) {
                10 -> text = String(model.array(), model.position(), value - model.position(), Charsets.UTF_8)
                21 -> score = Float.fromBits(value)
                24 -> type = value
            }
        }
        require(text.isNotEmpty())
        when (type) {
            1 -> {
                // MOSS stores normal pieces in strictly decreasing score order.
                require(score == (271 - id).toFloat())
                pieces[text] = id
            }
            2, 3 -> Unit // unknown and control IDs are never matched in user text
            4 -> {
                require(text.startsWith('<'))
                userSymbols.add(text)
                pieces[text] = id
            }
            6 -> bytes[text.substring(3, 5).toInt(16)] = id
            else -> error("Unsupported MOSS piece type")
        }
    }

    private class Merge(val left: Int, val right: Int, val end: Int, val id: Int)

    fun encode(text: String): IntArray {
        val input = normalizer.normalize(text)
        if (input.isEmpty()) return IntArray(0)
        // Linked list of live UTF-16 boundaries. A merge only changes its two neighbours.
        val prev = IntArray(input.length + 1)
        val next = IntArray(input.length + 1)
        val frozen = BooleanArray(input.length)
        val queue = PriorityQueue(11, compareBy<Merge> { it.id }.thenBy { it.left })
        fun offer(left: Int) {
            if (left < 0 || frozen[left]) return
            val right = next[left]
            if (right == input.length || frozen[right]) return
            val end = next[right]
            val id = pieces[input.substring(left, end)] ?: return
            queue.add(Merge(left, right, end, id))
        }

        var pos = 0
        prev[0] = -1
        while (pos < input.length) {
            val special = if (input[pos] == '<') userSymbols.firstOrNull { input.startsWith(it, pos) } else null
            frozen[pos] = special != null
            val end = pos + (special?.length ?: Character.charCount(input.codePointAt(pos)))
            prev[end] = pos
            next[pos] = end
            offer(prev[pos])
            pos = end
        }
        while (queue.isNotEmpty()) {
            val merge = queue.remove()
            val left = merge.left
            // Ignore candidates invalidated by an earlier overlapping merge.
            if (next[left] != merge.right || next[merge.right] != merge.end) continue
            next[left] = merge.end
            next[merge.right] = -1
            prev[merge.end] = left
            offer(prev[left])
            offer(left)
        }

        val result = ArrayList<Int>()
        pos = 0
        while (pos < input.length) {
            val piece = input.substring(pos, next[pos])
            val id = pieces[piece]
            if (id != null) result.add(id)
            else for (byte in piece.toByteArray()) result.add(bytes[byte.toInt() and 255])
            pos = next[pos]
        }
        return result.toIntArray()
    }

    /** The model's compiled nmt_nfkc double-array trie is keyed by UTF-8 bytes. */
    private class CharacterMap(model: ByteBuffer, end: Int) {
        private val trie: IntArray
        private val replacements: ByteArray

        init {
            val size = model.int
            require(size in 4..(end - model.position()) && size % 4 == 0)
            trie = IntArray(size / 4) { model.int }
            replacements = ByteArray(end - model.position()).also { model.get(it) }
        }

        private fun offset(unit: Int) = (unit ushr 10) shl ((unit and 512) ushr 6)

        fun normalize(text: String): String {
            val raw = text.toByteArray()
            val output = ByteArrayOutputStream(raw.size + 1)
            var pos = 0
            var space = true
            while (pos < raw.size) {
                var node = offset(trie[0])
                var replacement = -1
                var end = pos + 1
                // Longest prefix, including compositions spanning several code points.
                for (i in pos until raw.size) {
                    val label = raw[i].toInt() and 255
                    node = node xor label
                    val unit = trie[node]
                    if ((unit and (Int.MIN_VALUE or 255)) != label) break
                    node = node xor offset(unit)
                    if ((unit and 256) != 0) {
                        replacement = trie[node] and Int.MAX_VALUE
                        end = i + 1
                    }
                }
                val source = if (replacement >= 0) replacements else raw
                var start = if (replacement >= 0) replacement else pos
                val stop: Int
                if (replacement >= 0) {
                    var cursor = start
                    while (source[cursor].toInt() != 0) cursor++
                    stop = cursor
                } else {
                    while (end < raw.size && (raw[end].toInt() and 192) == 128) end++
                    stop = end
                }
                while (start < stop) {
                    val byte = source[start++].toInt()
                    if (byte == 32) space = true
                    else {
                        if (space) output.write(32)
                        space = false
                        output.write(byte)
                    }
                }
                pos = end
            }
            return output.toString("UTF-8").replace(' ', '▁')
        }
    }

    // ModelProto subset. For length-delimited fields, pass the exclusive end offset
    // so nested messages and strings can share the original backing array.
    private inline fun ByteBuffer.fields(end: Int = limit(), read: (Int, Int) -> Unit) {
        while (position() < end) {
            val tag = varint()
            when (tag and 7) {
                0 -> read(tag, varint())
                5 -> read(tag, int)
                2 -> {
                    val length = varint()
                    require(length in 0..(end - position()))
                    val stop = position() + length
                    read(tag, stop)
                    position(stop)
                }
                else -> error("Unsupported MOSS model field")
            }
        }
        require(position() == end)
    }

    private fun ByteBuffer.varint(): Int {
        var value = 0
        for (shift in 0..28 step 7) {
            val byte = get().toInt()
            value = value or ((byte and 127) shl shift)
            if (byte >= 0) return value
        }
        error("Invalid MOSS model integer")
    }
}
