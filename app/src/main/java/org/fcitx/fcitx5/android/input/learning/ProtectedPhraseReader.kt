// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Validates file-backed protection around the existing JNI parser; not a live native pin map. */
internal object ProtectedPhraseReader {
    private const val LIMIT = 1024 * 1024
    private data class Source(val root: File, val path: String)
    private data class Stamp(val present: Boolean, val size: Long = 0, val modified: Long = 0, val digest: String = "")

    fun read(userRoot: File, runtimeRoot: File, load: () -> Array<PinyinCustomPhrase>?): Set<String>? = try {
        val revision = FixedPhraseRevision.APP.readableRevision()
        if (revision < 0) null else {
            val sources = listOf(Source(userRoot.canonicalFile, "data/pinyin/customphrase"),
                Source(runtimeRoot.canonicalFile, "usr/share/fcitx5/pinyin/customphrase"))
            val before = sources.map(::stamp)
            if (before.none { it.present }) null else {
                val phrases = load()
                if (phrases == null || phrases.size > 5000) null else {
                    var chars = 0L
                    val words = linkedSetOf<String>()
                    for (phrase in phrases) {
                        chars += phrase.key.length.toLong() + phrase.value.length
                        if (chars > LIMIT) throw IOException("Decoded phrase protection exceeds limit")
                        if (phrase.enabled) words.add(phrase.value)
                    }
                    val after = sources.map(::stamp)
                    if (after != before || revision != FixedPhraseRevision.APP.readableRevision()) null
                    else words.toSet()
                }
            }
        }
    } catch (_: Exception) { null } // Uncertainty skips correction; never manufactures an empty set.

    private fun stamp(source: Source): Stamp {
        val root = source.root
        if (!root.isDirectory) throw IOException("Phrase root unavailable")
        val file = File(root, source.path)
        var parent = file.parentFile
        while (parent != null && parent != root) {
            if (parent.canonicalFile != parent.absoluteFile || (parent.exists() && !parent.isDirectory))
                throw IOException("Invalid phrase parent")
            parent = parent.parentFile
        }
        if (parent != root || file.canonicalFile != file.absoluteFile) throw IOException("Invalid phrase path")
        val directory = file.parentFile
        val names = directory.list()
        if (names == null && directory.exists()) throw IOException("Cannot inspect phrase directory")
        if (names?.contains(file.name) != true) return Stamp(false)
        if (!file.isFile || file.length() > LIMIT) throw IOException("Invalid phrase source")
        val size = file.length()
        val modified = file.lastModified()
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0
        file.inputStream().use { input ->
            val buffer = ByteArray(4096)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n > LIMIT - count) throw IOException("Phrase source exceeds limit")
                count += n
                digest.update(buffer, 0, n)
            }
        }
        if (!file.isFile || file.canonicalFile != file.absoluteFile || file.length() != size ||
            count.toLong() != size || file.lastModified() != modified) throw IOException("Phrase source changed")
        return Stamp(true, size, modified, digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
    }
}
