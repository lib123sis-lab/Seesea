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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex

internal object ApkTransfer {
    val lock = Mutex()
    private const val WORKERS = 4
    private val hosts = listOf("gh-proxy.org", "cdn.gh-proxy.org", "hub.ddayh.com",
        "gh.monlor.com", "edgeone.gh-proxy.org", "gh-proxy.com")

    suspend fun fetch(asset: ReleaseTransport.Release, file: File, routes: List<String>,
                      hashes: List<String>, progress: (Int, Int) -> Unit) {
        val urls = (routes.map { prefix ->
            if (prefix.endsWith("/assets/")) prefix + asset.name else prefix + asset.original
        } + hosts.map { "https://$it/" + asset.original } + asset.original).distinct()
        val scores = coroutineScope {
            urls.map { url -> async {
                val start = System.nanoTime()
                val elapsed = try {
                    range(url, 0L, minOf(asset.size, 32768L).toInt(), asset.size, true)
                    System.nanoTime() - start
                } catch (_: IOException) { Long.MAX_VALUE }
                url to elapsed
            } }.awaitAll().sortedBy { it.second }
        }
        val good = scores.count { it.second < Long.MAX_VALUE }
        val workers = (good + 1).coerceIn(2, 8)
        try {
            segmented(asset, file, scores.map { it.first }, UpdatePlan.UNIT, progress,
                hashes, workers, true) { url, off, length, total -> range(url, off, length, total, false) }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            fallback(file, asset.size) { ReleaseTransport.fetch(asset, it, progress) }
        }
    }

    internal class StorageFailure : IOException()

    internal suspend fun fallback(file: File, size: Long, fetch: suspend (File) -> Unit) {
        val state = File(file.path + ".resume")
        val spare = File(file.path + ".fallback")
        spare.delete()
        val dir = requireNotNull(file.parentFile)
        // Keep the verified ranges through a failed sequential retry whenever space permits.
        if (dir.usableSpace < size) {
            if (state.isFile && state.inputStream().use { input ->
                    generateSequence { input.read().takeIf { it >= 0 } }.any { it == 1 }
                }) throw StorageFailure()
            file.delete()
            if (dir.usableSpace < size) throw StorageFailure()
        }
        try {
            fetch(spare)
            currentCoroutineContext().ensureActive()
            if (!spare.renameTo(file) && !(file.delete() && spare.renameTo(file))) {
                throw IOException("Cannot publish download")
            }
            state.delete()
        } finally {
            spare.delete()
        }
    }

    internal suspend fun segmented(
        asset: ReleaseTransport.Release, file: File, urls: List<String>, chunk: Int,
        progress: (Int, Int) -> Unit,
        hashes: List<String> = emptyList(), workers: Int = WORKERS, adaptive: Boolean = false,
        read: suspend (String, Long, Int, Long) -> ByteArray
    ) {
        val count = ((asset.size + chunk - 1) / chunk).toInt()
        val state = File(file.path + ".resume")
        if (file.length() != asset.size || state.length() != count.toLong()) {
            RandomAccessFile(file, "rw").use { it.setLength(asset.size) }
            state.writeBytes(ByteArray(count))
        }
        val done = state.readBytes()
        val digest = MessageDigest.getInstance("SHA-256")
        if (hashes.isNotEmpty()) {
            require(hashes.size == count)
            RandomAccessFile(file, "r").use { old ->
                val buffer = ByteArray(chunk)
                for (i in done.indices) {
                    currentCoroutineContext().ensureActive()
                    if (done[i] != 1.toByte()) continue
                    val offset = i.toLong() * chunk
                    val length = minOf(chunk.toLong(), asset.size - offset).toInt()
                    old.seek(offset)
                    old.readFully(buffer, 0, length)
                    digest.update(buffer, 0, length)
                    if (UpdatePlan.hex(digest.digest()) != hashes[i]) done[i] = 0
                }
            }
            state.writeBytes(done)
        }
        val cursor = AtomicInteger()
        val finished = AtomicInteger(done.count { it == 1.toByte() })
        val lanes = minOf(count, workers)
        val maxBatch = if (adaptive) (Runtime.getRuntime().maxMemory() / 8 / lanes / chunk).toInt().coerceIn(1, 8) else 1
        progress(-lanes, finished.get() * 100 / count)
        coroutineScope {
            repeat(lanes) { worker ->
                launch {
                    var route = worker % urls.size
                    var batch = 1
                    val hash = MessageDigest.getInstance("SHA-256")
                    RandomAccessFile(file, "rw").use { output ->
                        RandomAccessFile(state, "rw").use { flags ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val (index, blocks) = synchronized(cursor) {
                                    while (cursor.get() < count && done[cursor.get()] == 1.toByte()) cursor.incrementAndGet()
                                    val index = cursor.get()
                                    while (cursor.get() < count && cursor.get() - index < batch &&
                                        done[cursor.get()] != 1.toByte()) cursor.incrementAndGet()
                                    index to (cursor.get() - index)
                                }
                                if (index >= count) break
                                val offset = index.toLong() * chunk
                                val length = minOf(chunk.toLong() * blocks, asset.size - offset).toInt()
                                var attempts = 0
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val start = System.nanoTime()
                                    val data = try {
                                        read(urls[route], offset, length, asset.size).also { bytes ->
                                            if (bytes.size != length) throw IOException("Short range")
                                            if (hashes.isNotEmpty()) repeat(blocks) { k ->
                                                hash.update(bytes, k * chunk, minOf(chunk, length - k * chunk))
                                                if (UpdatePlan.hex(hash.digest()) != hashes[index + k]) throw IOException("Bad range")
                                            }
                                        }
                                    } catch (e: IOException) {
                                        if (++attempts >= urls.size) throw e
                                        route = (route + 1) % urls.size
                                        batch = 1
                                        continue
                                    }
                                    val elapsed = System.nanoTime() - start
                                    if (adaptive) {
                                        if (elapsed > 8_000_000_000L) route = (route + 1) % urls.size
                                        batch = when {
                                            elapsed < 2_000_000_000L -> minOf(maxBatch, batch * 2)
                                            elapsed > 5_000_000_000L -> maxOf(1, batch / 2)
                                            else -> batch
                                        }
                                    }
                                    output.seek(offset)
                                    output.write(data)
                                    flags.seek(index.toLong())
                                    flags.write(ByteArray(blocks) { 1 })
                                    synchronized(cursor) {
                                        progress(-lanes, finished.addAndGet(blocks) * 100 / count)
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

    private suspend fun range(address: String, offset: Long, length: Int, size: Long, probe: Boolean): ByteArray {
        val conn = URL(address).openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout = if (probe) 3000 else 6000
            conn.readTimeout = if (probe) 3000 else 12000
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
