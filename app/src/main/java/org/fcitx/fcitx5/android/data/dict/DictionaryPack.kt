// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream

/** Read-only pack. One sorted, fixed-width posting per entry for each keyboard. */
internal class DictionaryPack private constructor(
    val batch: UserDictBatch,
    private val bytes: ByteBuffer,
    private val index: Int,
    private val aliases: IntArray
) {
    data class Summary(val accepted: Int, val skipped: Int)

    fun find(input: String, nine: Boolean, selected: String? = null): List<UserDictEntry> {
        if (input.isEmpty() || input.length > UserDictStore.MAX_CODE_LENGTH) return emptyList()
        val table = if (nine) index + batch.count * 8 else index
        val key = input.hashCode()
        var lo = 0
        var hi = batch.count
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (bytes.getInt(table + mid * 8) < key) lo = mid + 1 else hi = mid
        }
        if (lo == batch.count || bytes.getInt(table + lo * 8) != key) return emptyList()
        val view = bytes.duplicate().order(ByteOrder.BIG_ENDIAN)
        val result = ArrayList<UserDictEntry>()
        val stop = minOf(batch.count, lo + 256)
        while (lo < stop && result.size < 64 && bytes.getInt(table + lo * 8) == key) {
            view.position(bytes.getInt(table + lo * 8 + 4))
            val entry = view.entry()
            val actual = if (nine) digits(entry.code) else entry.code
            if (actual == input && (selected == null || selected == entry.code)) result.add(entry)
            lo++
        }
        return result
    }

    fun translations(text: String): List<UserDictEntry> {
        if (aliases.isEmpty()) return emptyList()
        val view = bytes.duplicate().order(ByteOrder.BIG_ENDIAN)
        return buildList {
            for (offset in aliases) {
                view.position(offset)
                val entry = view.entry()
                if (entry.word in text) add(entry)
                if (size == 128) break
            }
        }
    }

    // Keep only packed hashes and offsets, not up to 1,000,000 live strings. Compare
    // the original UTF-8 bytes on a hash match so collisions never drop valid terms.
    private class PairIndex(private val file: File, private val out: DataOutputStream) : java.io.Closeable {
        private var slots = LongArray(4096)
        private var size = 0
        private var reader: RandomAccessFile? = null

        private fun start(hash: Int) = (hash xor (hash ushr 16)) and slots.lastIndex

        fun add(code: ByteArray, word: ByteArray): Boolean {
            if (size >= slots.size / 2) {
                val old = slots
                slots = LongArray(old.size * 2)
                for (item in old) if (item != 0L) {
                    var index = start((item ushr 32).toInt())
                    while (slots[index] != 0L) index = (index + 1) and slots.lastIndex
                    slots[index] = item
                }
            }
            val hash = 31 * code.contentHashCode() + word.contentHashCode()
            var index = start(hash)
            while (slots[index] != 0L) {
                val item = slots[index]
                if ((item ushr 32).toInt() == hash && matches(item.toInt(), code, word)) return false
                index = (index + 1) and slots.lastIndex
            }
            slots[index] = (hash.toLong() shl 32) or out.size().toLong()
            size++
            return true
        }

        private fun matches(at: Int, code: ByteArray, word: ByteArray): Boolean {
            out.flush()
            val input = reader ?: RandomAccessFile(file, "r").also { reader = it }
            input.seek(at.toLong())
            val bytes = ByteArray(6 + code.size + word.size)
            if (at + bytes.size > out.size()) return false
            input.readFully(bytes)
            if (bytes[0].toInt() != code.size ||
                (bytes[2].toInt() and 255) * 256 + (bytes[3].toInt() and 255) != word.size) return false
            return code.indices.all { bytes[6 + it] == code[it] } &&
                word.indices.all { bytes[6 + code.size + it] == word[it] }
        }

        override fun close() { reader?.close() }
    }

    companion object {
        const val MAX_BYTES = 192 * 1024 * 1024
        private const val MAGIC = 0x53504431 // SPD1
        private const val KEYMAP = "22233344455566677778889999"
        private const val TRAILER = 12
        private fun digits(code: String) = buildString(code.length) {
            for (c in code) append(KEYMAP[c - 'a'])
        }
        private fun posting(code: String, offset: Int): Long =
            (code.hashCode().toLong() shl 32) or offset.toLong()

        private fun valid(entry: UserDictEntry): Boolean =
            entry.word.isNotBlank() && entry.word.codePointCount(0, entry.word.length) <= UserDictStore.MAX_PHRASE_LENGTH &&
                entry.word.none { it.isISOControl() || it == '\uFFFD' } &&
                entry.code.length in 1..UserDictStore.MAX_CODE_LENGTH && entry.code.all { it in 'a'..'z' } &&
                (entry.position == null || entry.position in 1..99) &&
                (entry.translation.isEmpty() || TranslationTerms.normalize(entry.translation) == entry.translation)

        private fun ByteBuffer.text(n: Int): String {
            require(n in 0..2048 && n <= remaining())
            if (n == 0) return ""
            return ByteArray(n).also { get(it) }.toString(Charsets.UTF_8)
        }
        private fun ByteBuffer.entry(): UserDictEntry {
            val codeSize = get().toInt() and 255
            val rank = get().toInt() and 255
            val wordSize = short.toInt() and 65535
            val translationSize = short.toInt() and 65535
            val code = text(codeSize)
            return UserDictEntry(text(wordSize), code, position = rank.takeIf { it != 0 },
                translation = text(translationSize))
        }

        fun build(target: File, name: String, produce: ((UserDictEntry) -> Unit) -> Unit): Summary {
            val checksum = CRC32()
            var count = 0
            var total = 0
            var letters = LongArray(4096)
            var numeric = LongArray(4096)
            val label = name.filterNot(Char::isISOControl).take(160).toByteArray()
            DataOutputStream(CheckedOutputStream(target.outputStream().buffered(65536), checksum)).use { out ->
                out.writeInt(MAGIC)
                out.writeLong(System.currentTimeMillis())
                out.writeShort(label.size)
                out.write(label)
                PairIndex(target, out).use { pairs ->
                    produce row@{ raw ->
                        require(++total <= DictionaryFormats.MAX_ROWS)
                        val entry = raw.copy(word = raw.word.trim(), code = raw.code.trim().lowercase())
                        if (valid(entry)) {
                            if (count >= letters.size) {
                                letters = letters.copyOf(count * 2)
                                numeric = numeric.copyOf(count * 2)
                            }
                            val code = entry.code.toByteArray()
                            val word = entry.word.toByteArray()
                            if (!pairs.add(code, word)) return@row
                            val translation = entry.translation.toByteArray()
                            val at = out.size()
                            require(at + 6 + code.size + word.size + translation.size +
                                (count + 1) * 16 + TRAILER <= MAX_BYTES)
                            letters[count] = posting(entry.code, at)
                            numeric[count] = posting(digits(entry.code), at)
                            out.writeByte(code.size)
                            out.writeByte(entry.position ?: 0)
                            out.writeShort(word.size)
                            out.writeShort(translation.size)
                            out.write(code)
                            out.write(word)
                            out.write(translation)
                            count++
                        }
                    }
                }
                val index = out.size()
                for (table in arrayOf(letters, numeric)) {
                    java.util.Arrays.sort(table, 0, count)
                    for (i in 0 until count) out.writeLong(table[i])
                }
                out.writeInt(index)
                out.writeInt(count)
                out.writeInt(checksum.value.toInt())
            }
            return Summary(count, total - count)
        }

        fun open(file: File, verify: Boolean): DictionaryPack {
            val data = DictionaryFormats.map(file).order(ByteOrder.BIG_ENDIAN)
            val trailer = data.limit() - TRAILER
            require(trailer >= 14 && data.int == MAGIC)
            val created = data.long
            val name = data.text(data.short.toInt() and 65535)
            require(name.length <= 160 && name.none(Char::isISOControl))
            val index = data.getInt(trailer)
            val count = data.getInt(trailer + 4)
            require(count in 1..DictionaryFormats.MAX_ROWS && index >= data.position() && index == trailer - count * 16)
            if (verify) {
                val crc = CRC32()
                val copy = data.duplicate()
                copy.position(0)
                copy.limit(trailer + 8)
                val block = ByteArray(32768)
                while (copy.hasRemaining()) {
                    val n = minOf(block.size, copy.remaining())
                    copy.get(block, 0, n)
                    crc.update(block, 0, n)
                }
                require(crc.value.toInt() == data.getInt(trailer + 8))
            }
            val aliases = ArrayList<Int>()
            val indexed = if (verify) LongArray(count) else null
            repeat(count) { row ->
                val at = data.position()
                if (verify) {
                    val entry = data.entry()
                    require(valid(entry))
                    if (entry.translation.isNotEmpty()) aliases.add(at)
                    indexed!![row] = posting(entry.code, at)
                } else {
                    val codeSize = data.get().toInt() and 255
                    data.get()
                    val wordSize = data.short.toInt() and 65535
                    val translationSize = data.short.toInt() and 65535
                    if (translationSize > 0) aliases.add(at)
                    data.position(at + 6 + codeSize + wordSize + translationSize)
                }
            }
            require(data.position() == index)
            if (indexed != null) {
                indexed.sort()
                for (i in 0 until count) {
                    val key = indexed[i]
                    require(key == data.getLong(index + i * 8))
                    val offset = key.toInt()
                    data.position(offset + 6)
                    indexed[i] = posting(digits(data.text(data.get(offset).toInt() and 255)), offset)
                }
                indexed.sort()
                for (i in 0 until count) require(indexed[i] == data.getLong(index + (i + count) * 8))
            }
            return DictionaryPack(UserDictBatch(file.nameWithoutExtension, name, created, count),
                data, index, aliases.toIntArray())
        }
    }
}
