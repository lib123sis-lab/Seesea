/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import java.io.File
import java.io.IOException

internal object SherpaIntegrity {
    fun valid(file: File, bytes: Long, sha256: String): Boolean {
        if (!file.isFile || file.length() != bytes || !sha256.matches(Regex("[0-9a-f]{64}"))) return false
        return runCatching {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } == sha256
        }.getOrDefault(false)
    }
    suspend fun <T> staging(parent: File, action: suspend (File) -> T): T {
        check(parent.isDirectory || parent.mkdirs())
        val dir = File.createTempFile("voice-stage-", ".tmp", parent)
        check(dir.delete() && dir.mkdir()) { "无法创建下载暂存目录" }
        try { return action(dir) } finally { dir.deleteRecursively() }
    }
    suspend fun fetchVerified(urls: List<String>, target: File, bytes: Long, digest: String,
                              attemptsPerUrl: Int = 1,
                              onFailure: (String, Int, Throwable) -> Unit = { _, _, _ -> },
                              fetch: suspend (String, File) -> Unit) {
        DownloadSources.attempt(urls, attemptsPerUrl, onFailure) { url ->
            target.delete()
            fetch(url, target)
            if (!valid(target, bytes, digest)) throw IOException("integrity mismatch")
        }
    }
}
