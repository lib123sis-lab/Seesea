// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal object ReleaseTransport {
    private val mirrors = listOf("https://gh-proxy.org/", "https://gh-proxy.com/")
    val sourceCount get() = mirrors.size + 1
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Metadata(
        val tag_name: String, val draft: Boolean, val prerelease: Boolean, val assets: List<Asset>,
        val body: String? = null
    )

    @Serializable
    data class Asset(
        val name: String, val size: Long, val state: String,
        val browser_download_url: String, val digest: String? = null
    )

    @Serializable
    data class Release(val name: String, val size: Long, val sha256: String, val original: String) {
        val urls get() = mirrors.map { it + original } + original
    }

    fun metadata(body: String): Metadata = json.decodeFromString<Metadata>(body)

    fun releases(body: String): List<Metadata> = json.decodeFromString(body)

    suspend fun lookup(api: String): String {
        val conn = URL(api).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = api.endsWith(".plan")
            conn.useCaches = false
            conn.connectTimeout = 10_000
            conn.readTimeout = 12_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "Seesea/${org.fcitx.fcitx5.android.BuildConfig.VERSION_NAME}")
            conn.setRequestProperty("Cache-Control", "no-cache")
            if (conn.responseCode != 200 || conn.url.protocol != "https") throw IOException("Release lookup failed")
            val bytes = java.io.ByteArrayOutputStream()
            conn.inputStream.use { stream ->
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (bytes.size() + count > 262144) throw IOException("Oversized metadata")
                    bytes.write(buffer, 0, count)
                }
            }
            return bytes.toString("UTF-8")
        } finally {
            conn.disconnect()
        }
    }

    suspend fun fetch(release: Release, target: File, progress: (Int, Int) -> Unit): Release {
        val urls = release.urls
        for ((index, address) in urls.withIndex()) {
            currentCoroutineContext().ensureActive()
            progress(index, 0)
            try {
                val conn = URL(address).openConnection() as HttpsURLConnection
                try {
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 20_000
                    conn.setRequestProperty("Accept-Encoding", "identity")
                    conn.setRequestProperty("User-Agent", "Seesea/${org.fcitx.fcitx5.android.BuildConfig.VERSION_NAME}")
                    if (conn.responseCode != 200 || conn.url.protocol != "https") throw IOException("HTTP")
                    val length = conn.getHeaderField("Content-Length")?.toLongOrNull()
                    if (length != null && length != release.size) throw IOException("Length")
                    conn.inputStream.use { input ->
                        verifiedCopy(input, target, release.size, release.sha256) { progress(index, it) }
                    }
                    return release
                } finally {
                    conn.disconnect()
                }
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                if (index == urls.lastIndex) throw error
            }
        }
        throw IOException("No sources")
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
