// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

internal object ApkTransfer {
    val lock = Mutex()
    private const val CHUNK = 4 * 1024 * 1024
    private const val WORKERS = 4
    private val hosts = listOf("edgeone.gh-proxy.org", "gh.monlor.com", "cdn.gh-proxy.org",
        "hub.ddayh.com", "gh-proxy.org", "gh-proxy.com")

    suspend fun fetch(asset: ReleaseTransport.Release, file: File, progress: (Int, Int) -> Unit) {
        val urls = hosts.map { "https://$it/" + asset.original } + asset.original
        try {
            segmented(asset, file, urls, CHUNK, progress, ::range)
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            // Servers that ignore Range still work with the complete, hash-checked transfer.
            file.delete()
            File(file.path + ".resume").delete()
            ReleaseTransport.fetch(asset, file, progress)
        }
    }

    internal suspend fun segmented(
        asset: ReleaseTransport.Release, file: File, urls: List<String>, chunk: Int,
        progress: (Int, Int) -> Unit,
        read: suspend (String, Long, Int, Long) -> ByteArray
    ) {
        val count = ((asset.size + chunk - 1) / chunk).toInt()
        val state = File(file.path + ".resume")
        if (file.length() != asset.size || state.length() != count.toLong()) {
            RandomAccessFile(file, "rw").use { it.setLength(asset.size) }
            state.writeBytes(ByteArray(count))
        }
        val done = state.readBytes()
        val cursor = AtomicInteger()
        val finished = AtomicInteger(done.count { it == 1.toByte() })
        val lanes = minOf(count, WORKERS, urls.size)
        progress(-lanes, finished.get() * 100 / count)
        coroutineScope {
            repeat(lanes) { worker ->
                launch {
                    var route = worker
                    RandomAccessFile(file, "rw").use { output ->
                        RandomAccessFile(state, "rw").use { flags ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val index = cursor.getAndIncrement()
                                if (index >= count) break
                                if (done[index] == 1.toByte()) continue
                                val offset = index.toLong() * chunk
                                val length = minOf(chunk.toLong(), asset.size - offset).toInt()
                                var attempts = 0
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val data = try {
                                        read(urls[route], offset, length, asset.size).also {
                                            if (it.size != length) throw IOException("Short range")
                                        }
                                    } catch (e: IOException) {
                                        if (++attempts >= urls.size) throw e
                                        route = (route + 1) % urls.size
                                        continue
                                    }
                                    output.seek(offset)
                                    output.write(data)
                                    flags.seek(index.toLong())
                                    flags.write(1)
                                    synchronized(cursor) {
                                        progress(-lanes, finished.incrementAndGet() * 100 / count)
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        state.delete()
        if (hash.digest().joinToString("") { "%02x".format(it) } != asset.sha256) {
            file.delete()
            throw IOException("APK checksum mismatch")
        }
    }

    internal fun checkRange(code: Int, header: String?, start: Long, length: Int, total: Long) {
        if (code != 206 || header != "bytes $start-${start + length - 1}/$total")
            throw IOException("Unexpected content range")
    }

    private suspend fun range(address: String, offset: Long, length: Int, size: Long): ByteArray {
        val conn = URL(address).openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout = 6000
            conn.readTimeout = 12000
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("Range", "bytes=$offset-${offset + length - 1}")
            val code = conn.responseCode
            if (conn.url.protocol != "https") throw IOException("HTTPS required")
            checkRange(code, conn.getHeaderField("Content-Range"), offset, length, size)
            val bytes = ByteArray(length)
            conn.inputStream.use { input ->
                var pos = 0
                val start = System.nanoTime()
                while (pos < length) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(bytes, pos, minOf(65536, length - pos))
                    if (n < 0) throw IOException("Incomplete range")
                    pos += n
                    val elapsed = System.nanoTime() - start
                    if (elapsed > 12_000_000_000L && pos < length && pos * 1_000_000_000L / elapsed < 65536)
                        throw IOException("Slow route")
                }
            }
            return bytes
        } finally {
            conn.disconnect()
        }
    }
}
