// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.Writer

/** No full-file String, including when the entry comes directly from a legacy ZIP stream. */
internal object RankingBackupIO {
    private const val MAX_LINE_BYTES = 1024 * 1024

    fun write(output: OutputStream, maxBytes: Int, checkCancelled: () -> Unit = {}, block: (Writer) -> Unit) {
        val bounded = object : OutputStream() {
            var bytes = 0
            override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                checkCancelled()
                require(length <= maxBytes - bytes) { "学习记录过大" }
                output.write(buffer, offset, length)
                bytes += length
            }
        }
        bounded.bufferedWriter().use(block)
    }

    fun <T> read(input: InputStream, block: (Sequence<String>) -> T): T {
        val bounded = object : FilterInputStream(input) {
            var bytes = 0
            var column = 0
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val n = super.read(buffer, offset, length)
                if (n <= 0) return n
                require(n <= UserCandidateRanker.MAX_IMPORT_BYTES - bytes) { "学习记录过大" }
                bytes += n
                for (i in offset until offset + n) {
                    when (buffer[i].toInt()) {
                        10, 13 -> column = 0
                        else -> require(++column <= MAX_LINE_BYTES) { "单条学习记录过长" }
                    }
                }
                return n
            }
            override fun close() = Unit // Caller owns the stream (possibly another ZIP entry).
        }
        return InputStreamReader(bounded, Charsets.UTF_8.newDecoder()).buffered().useLines(block)
    }

    fun validate(row: StoredChoice) {
        require(row.count > 0.0 && row.count.isFinite() && row.used >= 0 && row.at >= 0 &&
            row.key.code.isNotBlank() && row.key.word.isNotBlank()) { "学习记录格式不正确" }
        // The two strings may occupy up to three UTF-8 bytes per UTF-16 unit. Only unusually
        // long records need an exact length check. Reserve space for all numeric fields.
        if (row.key.code.length + row.key.word.length > (MAX_LINE_BYTES - 80) / 3) {
            require(row.key.code.toByteArray().size + row.key.word.toByteArray().size <= MAX_LINE_BYTES - 80) {
                "单条学习记录过长"
            }
        }
    }
}
