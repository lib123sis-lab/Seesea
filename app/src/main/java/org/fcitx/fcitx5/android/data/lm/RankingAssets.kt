/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Read the exact asset range, not the APK header or the neighbouring entries. */
internal object RankingAssets {
    const val BIGRAM = "word-bigram.bin"
    const val MODEL = "word-lm-all-int8.onnx"
    const val VOCAB = "word-lm-vocab.txt"

    fun map(context: Context, name: String): ByteBuffer =
        context.assets.openFd("ranking/$name").use { asset ->
            // A raw FileInputStream channel uses absolute APK offsets, including on API 34+.
            FileInputStream(asset.fileDescriptor).use { stream ->
                mapRange(stream.channel, asset.startOffset, asset.length)
            }
        }

    internal fun mapRange(channel: FileChannel, offset: Long, length: Long): ByteBuffer {
        require(offset >= 0L && length in 1..Int.MAX_VALUE.toLong() && offset <= channel.size() - length)
        return channel.map(FileChannel.MapMode.READ_ONLY, offset, length)
    }

    // Only remove our obsolete packaged copies after the corresponding replacement loaded.
    // User learning data and imported fonts have separate roots and are never traversed.
    fun retireBigram(filesDir: File) = retire(filesDir, BIGRAM, "word-trigram.bin")
    fun retireNeural(filesDir: File) = retire(filesDir, MODEL, VOCAB, ".asset-version")

    private fun retire(filesDir: File, vararg names: String) {
        val dir = File(filesDir, "lm")
        if (!dir.isDirectory) return
        for (name in names) {
            val copy = File(dir, name)
            if (copy.isFile) copy.delete()
        }
        // Leave the directory in place. Other local model files may be present.
    }
}
