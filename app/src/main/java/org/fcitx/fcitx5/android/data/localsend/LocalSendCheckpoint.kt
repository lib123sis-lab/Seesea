// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.File
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Only bytes survive a process death. Never restore a session, token or approval.
 * Re-selecting the same document requires a new approval and a matching sender
 * capability over pinned TLS. The receiver publishes only after full SHA-256.
 */
internal object LocalSendCheckpoint {
    const val MIN_BYTES = 1024L * 1024
    private const val TTL = 24L * 60 * 60 * 1000
    // Windows can round a fresh exFAT write up to the next two-second boundary.
    // Account for that only on the future side. Expiry remains 24 hours.
    private const val MAX_WRITE_ROUNDING_MS = 2_000L
    private val validAge = -MAX_WRITE_ROUNDING_MS..TTL
    private val hex = Regex("[0-9a-f]{64}")
    private val writing = mutableSetOf<File>()

    fun capability(secret: String, peer: String, hash: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        return LocalSendFingerprint.hex(mac.doFinal("Seesea-resume-v1/$peer/$hash".toByteArray()))
    }

    private fun folder(root: File) = File(root.absoluteFile.parentFile, ".seesea-resume-v1")

    fun path(root: File, receiver: String, sender: String, entry: LocalSendProtocol.FileEntry): File? {
        if (entry.size < MIN_BYTES || !hex.matches(entry.sha256.orEmpty()) ||
            !hex.matches(entry.resumeKey.orEmpty()) || !hex.matches(sender) || !hex.matches(receiver)) return null
        val dir = folder(root)
        if ((!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) ||
            dir.canonicalFile != File(requireNotNull(root.absoluteFile.parentFile).canonicalFile, dir.name)) return null
        val key = listOf(receiver, sender, entry.resumeKey, entry.sha256, entry.size, entry.fileName).joinToString("/")
        val file = File(dir.canonicalFile, LocalSendFingerprint.ofDer(key.toByteArray()) + ".part")
        return file.takeIf { it.canonicalFile == it && (!it.exists() || it.isFile) }
    }

    @Synchronized fun claim(file: File): Boolean = writing.add(file)
    @Synchronized fun release(file: File) { writing.remove(file) }

    @Synchronized fun discard(file: File) {
        if (file !in writing) file.delete()
    }

    @Synchronized fun prune(root: File, now: Long = System.currentTimeMillis()) {
        val dir = folder(root)
        if (!dir.isDirectory || dir.canonicalFile != File(requireNotNull(root.absoluteFile.parentFile).canonicalFile, dir.name)) return
        dir.canonicalFile.listFiles()?.forEach {
            if (it !in writing && it.name.endsWith(".part") && hex.matches(it.name.removeSuffix(".part")) &&
                it.isFile && it.canonicalFile == it && now - it.lastModified() !in validAge) it.delete()
        }
    }

    fun prefix(file: File, length: Long, cancelled: () -> Boolean = { false }): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        var left = length
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (left > 0) {
                if (cancelled()) return null
                val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n <= 0) return null
                digest.update(buffer, 0, n)
                left -= n
            }
        }
        return LocalSendFingerprint.hex(digest.digest())
    }
}
