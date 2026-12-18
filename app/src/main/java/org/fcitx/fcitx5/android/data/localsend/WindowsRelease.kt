// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Public release only. No device identity, clipboard data or LAN addresses are sent. */
internal object WindowsRelease {
    const val FILE_NAME = "Seesea-v0.69.2-Windows-x64.exe"
    const val ORIGINAL = "https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.69.2/Seesea-v0.69.2-Windows-x64.exe"
    const val SIZE = 79_728_594L
    const val SHA256 = "ae8f2216cb0595d6bb65475addf7328e1bdc4c5471aea1fadb0124921bb48765"
    val urls = listOf("https://gh-proxy.org/$ORIGINAL", "https://gh-proxy.com/$ORIGINAL", ORIGINAL)

    suspend fun fetch(target: File, progress: (Int, Int) -> Unit) {
        for ((index, address) in urls.withIndex()) {
            currentCoroutineContext().ensureActive()
            progress(index, 0)
            try {
                val conn = URL(address).openConnection() as HttpsURLConnection
                try {
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 20_000
                    conn.setRequestProperty("Accept-Encoding", "identity")
                    conn.setRequestProperty("User-Agent", "Seesea/0.69.2")
                    if (conn.responseCode != 200 || conn.url.protocol != "https") throw IOException("HTTP")
                    val length = conn.getHeaderField("Content-Length")?.toLongOrNull()
                    if (length != null && length != SIZE) throw IOException("Length")
                    conn.inputStream.use { input ->
                        verifiedCopy(input, target, SIZE, SHA256) { progress(index, it) }
                    }
                    return
                } finally {
                    conn.disconnect()
                }
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                if (index == urls.lastIndex) throw error
            }
        }
    }

    internal suspend fun verifiedCopy(
        input: InputStream, target: File, size: Long, sha256: String, progress: (Int) -> Unit
    ) {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var received = 0L
        var last = -1
        var verified = false
        try {
            target.outputStream().buffered().use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    received += n
                    if (received > size) throw IOException("Too large")
                    output.write(buffer, 0, n)
                    hash.update(buffer, 0, n)
                    val percent = (received * 100 / size).toInt()
                    if (percent != last) {
                        progress(percent)
                        last = percent
                    }
                }
            }
            if (received != size || hash.digest().joinToString("") { "%02x".format(it) } != sha256) {
                throw IOException("Incomplete or invalid download")
            }
            verified = true
        } finally {
            if (!verified) target.delete()
        }
    }
}
