// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.storage

import java.io.File
import java.security.MessageDigest

/** Retire only byte-identical downloads from the old handwriting-v1 catalogue. */
internal object LegacyHandwritingCleanup {
    private val models = mapOf(
        "rec.onnx" to (16534782L to "da72dc72ca4dc220df0dfde68c1dedc31c58d3e76a25871122e5056227d50092"),
        "characters.txt" to (74012L to "d1979e9f794c464c0d2e0b70a7fe14dd978e9dc644c0e71f14158cdf8342af1b"),
        "handwriting-zh_CN.model" to (26834816L to "e16153d1ff267cd479aea260d6f71a3edda8b4ba06db2d121513adda65a4449e")
    )
    private val archive = 31891480L to "de64c2691bba572ebb7543279aae98e20049124f8b221d8c89891c4ae0648a5c"

    internal fun retire(file: File, spec: Pair<Long, String>): Boolean {
        if (!file.isFile || file.canonicalFile != file || file.length() != spec.first) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (hash != spec.second || file.canonicalFile != file || file.length() != spec.first) return false
        check(file.delete() || !file.exists())
        return true
    }

    fun run(files: File, cache: File) {
        val data = files.canonicalFile
        val temp = cache.canonicalFile
        for (name in listOf("handwriting-models", "handwriting-hi")) {
            for (dir in listOf(File(data, name), File(temp, "handwriting-models.tmp-$name"))) {
                if (!dir.isDirectory || dir.canonicalFile != dir) continue
                for ((key, spec) in models) retire(File(dir, key), spec)
                if (dir.list()?.isEmpty() == true) check(dir.delete() || !dir.exists())
            }
        }
        retire(File(temp, "handwriting-models.zip"), archive)
    }
}
