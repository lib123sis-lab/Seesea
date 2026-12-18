/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import android.content.Context
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * Memory mapped Chinese bigram model trained from a Wikipedia extract against the same vocabulary
 * that the shipped pinyin dictionary uses.
 *
 * Both assets are stored uncompressed (`androidResources { noCompress += "bin" }`) so that they can
 * be mapped instead of copied. Loading is lazy: [open] is only called when a dictation result needs
 * correction, and [close] drops the mapping when the system asks for memory back.
 *
 * Bigram layout (little endian, version 1):
 *
 * ```
 * 0   magic "ZBG1"            4 version
 * 8   vocabCount              12 bigramCount
 * 16  unigramOffset           20 offsetsOffset
 * 24  entriesOffset           28 unigramMin (f32)
 * 32  unigramScale (f32)      36 bigramMin (f32)
 * 40  bigramScale (f32)       44 reserved
 * ```
 *
 * Vocabulary layout (little endian, version 1):
 *
 * ```
 * 0   magic "ZBH1"            4 version
 * 8   count                   12 hashes i64[count], sorted ascending
 * ```
 *
 * The vocabulary is a sorted array of FNV-1a 64-bit hashes of the words: with the expanded
 * 870k-entry lexicon a `HashMap<String, Int>` would cost tens of megabytes in the IME process for
 * lookups that only touch a few thousand candidate words. The mapping is binary-searched instead.
 */
internal class BigramModel private constructor(
    private val buffer: ByteBuffer,
    private val vocabBuffer: ByteBuffer,
    val vocabSize: Int,
    val bigramCount: Int,
    private val unigramOffset: Int,
    private val offsetsOffset: Int,
    private val entriesOffset: Int,
    private val unigramMin: Float,
    private val unigramScale: Float,
    private val bigramMin: Float,
    private val bigramScale: Float,
) : Closeable, BigramScorer {

    override fun id(word: String): Int {
        val target = hash64(word.toByteArray(Charsets.UTF_8))
        var low = 0
        var high = vocabSize - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val candidate = vocabBuffer.getLong(VOCAB_HEADER + middle * 8)
            when {
                candidate < target -> low = middle + 1
                candidate > target -> high = middle - 1
                else -> return middle
            }
        }
        return -1
    }

    private fun hash64(bytes: ByteArray): Long {
        var value = -0x340D631B7BDDDCDBL // 0xCBF29CE484222325 as a signed long
        for (byte in bytes) {
            value = value xor (byte.toLong() and 0xFF)
            value *= 0x100000001B3L
        }
        return value
    }

    override fun unigram(id: Int): Float {
        if (id < 0 || id >= vocabSize) return unigramMin
        val quantized = buffer.getShort(unigramOffset + id * 2).toInt() and 0xFFFF
        return unigramMin + quantized * unigramScale
    }

    override fun normalizedBigram(prev: Int, next: Int): Float =
        bigram(prev, next) - bigramMin

    private fun bigram(prev: Int, next: Int): Float {
        if (prev < 0 || next < 0 || prev >= vocabSize) return bigramMin
        val start = buffer.getInt(offsetsOffset + prev * 4)
        val end = buffer.getInt(offsetsOffset + (prev + 1) * 4)
        var low = start
        var high = end - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val base = entriesOffset + middle * ENTRY_BYTES
            val candidate = buffer.getInt(base)
            when {
                candidate < next -> low = middle + 1
                candidate > next -> high = middle - 1
                else -> {
                    val quantized = buffer.getShort(base + 4).toInt() and 0xFFFF
                    return bigramMin + quantized * bigramScale
                }
            }
        }
        return bigramMin
    }

    override fun close() {
        // MappedByteBuffer has no explicit unmap on Android; dropping the reference lets the GC
        // reclaim the mapping once no scorer holds it.
        vocabSize
    }

    companion object {
        private const val ASSET = "langmodel/zh-bigram.bin"
        private const val VOCAB_ASSET = "langmodel/vocab.bin"
        private const val MAGIC = 0x3147425A // "ZBG1" little endian
        private const val VOCAB_MAGIC = 0x3148425A // "ZBH1" little endian
        private const val HEADER_SIZE = 48
        private const val VOCAB_HEADER = 12
        private const val ENTRY_BYTES = 6
        private const val SUPPORTED_VERSION = 1

        fun open(context: Context): BigramModel? = runCatching {
                val buffer = mapAsset(context, ASSET)
                val vocabBuffer = mapAsset(context, VOCAB_ASSET)
                parse(buffer, vocabBuffer)
            }.getOrNull()

        /** JVM friendly loader used by the offline evaluation tests. */
        fun open(bigram: java.io.File, vocabularyFile: java.io.File): BigramModel? = runCatching {
            val buffer = mapFile(bigram)
            val vocabBuffer = mapFile(vocabularyFile)
            parse(buffer, vocabBuffer)
        }.getOrNull()

        private fun mapAsset(context: Context, name: String): ByteBuffer {
            val descriptor = context.assets.openFd(name)
            return FileInputStream(descriptor.fileDescriptor).use { stream ->
                stream.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    descriptor.startOffset,
                    descriptor.declaredLength,
                ).order(ByteOrder.LITTLE_ENDIAN)
            }
        }

        private fun mapFile(file: java.io.File): ByteBuffer =
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
                    .order(ByteOrder.LITTLE_ENDIAN)
            }

        private fun parse(buffer: ByteBuffer, vocabBuffer: ByteBuffer): BigramModel? {
            if (buffer.limit() < HEADER_SIZE) return null
            if (buffer.getInt(0) != MAGIC) return null
            if (buffer.getInt(4) != SUPPORTED_VERSION) return null
            val vocabSize = buffer.getInt(8)
            if (vocabBuffer.limit() < VOCAB_HEADER) return null
            if (vocabBuffer.getInt(0) != VOCAB_MAGIC) return null
            if (vocabBuffer.getInt(4) != SUPPORTED_VERSION) return null
            if (vocabBuffer.getInt(8) != vocabSize) return null
            if (vocabBuffer.limit() < VOCAB_HEADER + vocabSize * 8) return null
            return BigramModel(
                buffer = buffer,
                vocabBuffer = vocabBuffer,
                vocabSize = vocabSize,
                bigramCount = buffer.getInt(12),
                unigramOffset = buffer.getInt(16),
                offsetsOffset = buffer.getInt(20),
                entriesOffset = buffer.getInt(24),
                unigramMin = buffer.getFloat(28),
                unigramScale = buffer.getFloat(32),
                bigramMin = buffer.getFloat(36),
                bigramScale = buffer.getFloat(40),
            )
        }
    }
}
