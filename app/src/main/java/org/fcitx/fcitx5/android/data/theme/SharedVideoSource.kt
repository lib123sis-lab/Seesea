// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import java.io.File
import java.security.MessageDigest

/** Immutable content-addressed video originals. Crops and playback ranges remain per theme. */
internal object SharedVideoSource {
    private val pattern = Regex("video-[a-f0-9]{64}-src")
    fun shared(name: String) = pattern.matches(name)
    private fun sha(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(131072)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun store(source: File, directory: File): File {
        val hash = sha(source)
        val dest = File(directory, "video-$hash-src")
        if (dest.isFile && dest.length() == source.length() && sha(dest) == hash) return dest
        val temp = File.createTempFile("video-", ".part", directory)
        try {
            source.copyTo(temp, overwrite = true)
            check(temp.renameTo(dest))
        } finally { temp.delete() }
        return dest
    }
}
