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

    private val knownCopies = mapOf(
        "word-bigram.bin" to listOf(2396838L to "757335b127b7b6dceb94d53631e8c9de400253d3c08a7a03cd07bd12a446fd20"),
        "word-trigram.bin" to listOf(6404368L to "6c568291be07e7eb562693d2d23443c2c661039f90b525944eadc95bf40b6195"),
        "word-lm-all-int8.onnx" to listOf(15390063L to "8f8dfd860bc2cd1d0eda62ea84b0670169d9a11d25fc9b1e700ac8a829fe4e27", 6328073L to "d978484a8abe2a1f4ef01f6da3f4df4051c6fdbce997bda191a8830ff40fbb2f"),
        "word-lm-vocab.txt" to listOf(248849L to "3d936ce2a6422a949b472fac730bab78df60190dc72c061cc6a044c37d0031e2", 113635L to "c878580f85be4c754fbff93204aa345e5726523904d41bdd83092afbf2747504"),
        ".asset-version" to listOf(1L to "6b86b273ff34fce19d6b804eff5a3f5747ada4eaa22f1d49c01e52ddb7875b4b", 1L to "d4735e3a265e16eee03f59718b9b5d03019c07d8b6c51f90da3a666eec13ab35"),
    )

    private fun retire(filesDir: File, vararg names: String) {
        // Cleanup failure must never prevent a successfully mapped model from being used.
        runCatching {
            val dir = File(filesDir.canonicalFile, "lm")
            if (!dir.isDirectory || dir.canonicalFile != dir) return
            for (name in names) {
                val file = File(dir, name)
                for (spec in knownCopies.getValue(name)) {
                    if (org.fcitx.fcitx5.android.data.storage.LegacyHandwritingCleanup.retire(file, spec)) break
                }
            }
        }
    }
}
