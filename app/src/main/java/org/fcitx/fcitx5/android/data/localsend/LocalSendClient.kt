// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Minimal HTTPS/1.1 client for the LocalSend API.
 *
 * We deliberately do not use [java.net.HttpURLConnection]: the Android stack negotiates HTTP/2 via
 * ALPN and its connection pooling misbehaves against the small .NET server used by the desktop
 * companion (handshakes reset). A plain pinned TLS socket speaking HTTP/1.1 works with both ends.
 */
class LocalSendClient(
    private val host: String,
    private val port: Int,
    private val protocol: String,
    private val fingerprint: String,
    /** iOS LocalSend 的服务端会发 CertificateRequest；不带客户端证书会被 TLSV1_ALERT_CERTIFICATE_REQUIRED 中断。 */
    private val identity: SelfSignedCertificate.Identity? = null,
    private val connections: LocalSendConnections? = null
) {
    fun info(): LocalSendProtocol.Info {
        val text = get("${base()}/info")
        return LocalSendProtocol.Info.parse(text) ?: throw IOException("peer returned an invalid info document")
    }

    fun register(device: LocalSendProtocol.Device) {
        request("POST", "${base()}/register", device.registerJson())
    }

    internal class ApprovalFailure(val status: Int) : IOException("Receiver confirmation HTTP $status")

    fun prepareUpload(
        request: LocalSendProtocol.PrepareUploadRequest,
    ): LocalSendProtocol.PrepareUploadResponse {
        val response = requestResponse("POST", "${base()}/prepare-upload", request.json())
        if (response.code == 204 && request.files.values.singleOrNull()?.preview != null) {
            return LocalSendProtocol.PrepareUploadResponse("", emptyMap(), completedWithoutUpload = true)
        }
        val text = response.body
        return LocalSendProtocol.PrepareUploadResponse.parse(text)
            ?: throw IOException("peer rejected the upload: ${text.take(200)}")
    }

    internal fun cancelUpload(sessionId: String) {
        if (sessionId.isNotBlank()) {
            requestResponse("POST", "${base()}/cancel?sessionId=${encode(sessionId)}", "{}", shortTimeout = true)
        }
    }

    fun upload(sessionId: String, fileId: String, token: String, file: File, progress: (Long) -> Unit) =
        uploadApproved(sessionId, fileId, token, file, false, { false }, progress = progress)

    private class UploadRejected(code: Int) : IOException("upload failed: HTTP $code")

    internal fun uploadApproved(sessionId: String, fileId: String, token: String, file: File,
                                resumable: Boolean, cancelled: () -> Boolean, start: Long = 0, progress: (Long) -> Unit) {
        val query = "?sessionId=${encode(sessionId)}&fileId=${encode(fileId)}&token=${encode(token)}"
        try {
            sendRange(query + if (resumable) "&offset=$start" else "", file, start, progress)
        } catch (failure: IOException) {
            if (!resumable || failure is UploadRejected || cancelled()) throw failure
            var previous = start
            var lastFailure = failure
            for (delay in listOf(350L, 1100L, 2600L, 4500L, 7000L)) {
                var remaining = delay
                while (remaining > 0L) {
                    if (cancelled()) throw lastFailure
                    val step = minOf(remaining, 100L)
                    Thread.sleep(step)
                    remaining -= step
                }
                if (cancelled()) throw failure
                val offset = try {
                    requestResponse("POST", "${base()}/resume$query", "", shortTimeout = true).body.toLongOrNull()
                } catch (_: IOException) { null } ?: continue
                if (offset <= previous || offset >= file.length() || cancelled()) throw lastFailure
                previous = offset
                try {
                    return sendRange("$query&offset=$offset", file, offset, progress)
                } catch (retry: IOException) {
                    if (retry is UploadRejected || cancelled()) throw retry
                    lastFailure = retry
                }
            }
            throw lastFailure
        }
    }

    private fun sendRange(query: String, file: File, offset: Long, progress: (Long) -> Unit) {
        val length = file.length() - offset
        val url = "${base()}/upload$query"
        withConnection { ssl ->
            val head = buildString {
                append("POST ${path(url)} HTTP/1.1\r\n")
                append("Host: $host:$port\r\n")
                append("User-Agent: penguin-ime\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Content-Length: $length\r\n")
                append("Connection: close\r\n\r\n")
            }
            ssl.outputStream.write(head.toByteArray(Charsets.UTF_8))
            file.inputStream().use { input ->
                input.channel.position(offset)
                LocalSendPayload.write(input, ssl.outputStream, length) { progress(it + offset) }
            }
            ssl.outputStream.flush()
            val response = readResponse(ssl.inputStream)
            if (response.code in 400..499 || response.code == 507) throw UploadRejected(response.code)
            if (response.code !in 200..299 || !LocalSendProtocol.uploadAccepted(response.body)) {
                throw IOException("upload failed: HTTP ${response.code} ${response.body}")
            }
        }
    }

    /** Pushes clipboard text through the /text extension endpoint. */
    fun sendText(text: String, self: LocalSendProtocol.Device? = null) {
        require(text.toByteArray(Charsets.UTF_8).size in 1..LocalSendProtocol.MAX_CLIPBOARD_BYTES)
        val payload = linkedMapOf<String, Any>("text" to text)
        self?.let { payload["info"] = requireNotNull(MiniJson.parseObject(it.registerJson())) }
        request("POST", "${base()}/text", MiniJson.write(payload))
    }

    private fun get(url: String): String = request("GET", url, null)

    private fun request(method: String, url: String, body: String?): String =
        requestResponse(method, url, body).body

    private fun requestResponse(
        method: String,
        url: String,
        body: String?,
        shortTimeout: Boolean = false,
    ): Response = withConnection(shortTimeout) { ssl ->
        val bytes = body?.toByteArray(Charsets.UTF_8)
        val confirmation = LocalSendProtocol.Confirmation.required(url)
        if (confirmation) ssl.soTimeout = LocalSendProtocol.Confirmation.TIMEOUT_MS
        val head = buildString {
            append("$method ${path(url)} HTTP/1.1\r\n")
            append("Host: $host:$port\r\n")
            append("User-Agent: penguin-ime\r\n")
            if (confirmation) append("${LocalSendProtocol.Confirmation.HEADER}: ${LocalSendProtocol.Confirmation.SECONDS}\r\n")
            append("Accept: application/json\r\n")
            if (bytes != null) {
                append("Content-Type: $CONTENT_TYPE_JSON\r\n")
                append("Content-Length: ${bytes.size}\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        ssl.outputStream.write(head.toByteArray(Charsets.UTF_8))
        if (bytes != null) ssl.outputStream.write(bytes)
        ssl.outputStream.flush()
        val response = readResponse(ssl.inputStream)
        if (confirmation && LocalSendProtocol.Confirmation.refused(response.code))
            throw ApprovalFailure(response.code)
        if (response.code !in 200..299) throw IOException("HTTP ${response.code}: ${response.body}")
        response
    }

    private fun <T> withConnection(shortTimeout: Boolean = false, block: (SSLSocket) -> T): T {
        if (!protocol.equals("https", true) || fingerprint.isBlank()) throw IOException("Missing HTTPS fingerprint")
        val plain = Socket()
        if (connections?.attach(plain) == false) throw IOException("Transfer stopped")
        try {
            plain.connect(InetSocketAddress(host, portForHost()), if (shortTimeout) 1500 else CONNECT_TIMEOUT_MS)
            plain.soTimeout = if (shortTimeout) 1500 else READ_TIMEOUT_MS
            val ssl = factory().createSocket(plain, host, portForHost(), true) as SSLSocket
            ssl.soTimeout = plain.soTimeout
            ssl.startHandshake()
            val peer = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
            if (peer != null && fingerprint.isNotBlank() && !LocalSendFingerprint.matches(fingerprint, peer)) {
                throw IOException("peer certificate does not match the expected fingerprint")
            }
            return block(ssl)
        } finally {
            connections?.detach(plain)
            runCatching { plain.close() }
        }
    }

    private fun base(): String = "$protocol://$host:${portForHost()}${LocalSendProtocol.API_PREFIX}"

    private fun portForHost(): Int = if (port > 0) port else LocalSendProtocol.DEFAULT_PORT

    private fun path(url: String): String {
        val withoutScheme = url.substringAfter("://")
        val start = withoutScheme.indexOf('/')
        return if (start >= 0) withoutScheme.substring(start) else "/"
    }

    private fun readResponse(input: InputStream): Response {
        val head = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte < 0) throw IOException("connection closed before the response head")
            head.append(byte.toChar())
            if (head.length > 16 * 1024) throw IOException("Response headers too large")
            if (head.endsWith("\r\n\r\n")) break
        }
        val lines = head.toString().split("\r\n")
        val status = lines.firstOrNull().orEmpty()
        val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("bad status line: $status")
        var length = -1L
        var chunked = false
        for (line in lines.drop(1)) {
            val index = line.indexOf(':')
            if (index <= 0) continue
            val name = line.substring(0, index).trim().lowercase(Locale.ROOT)
            val value = line.substring(index + 1).trim()
            when (name) {
                "content-length" -> length = value.toLongOrNull() ?: -1L
                "transfer-encoding" -> chunked = value.contains("chunked", ignoreCase = true)
            }
        }
        if (length > MAX_RESPONSE) throw IOException("Response too large")
        val body = when {
            chunked -> readChunked(input)
            length >= 0 -> {
                val data = ByteArray(length.toInt().coerceAtLeast(0))
                var offset = 0
                while (offset < data.size) {
                    val read = input.read(data, offset, data.size - offset)
                    if (read <= 0) break
                    offset += read
                }
                String(data, 0, offset, Charsets.UTF_8)
            }
            else -> {
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    if (output.size() + n > MAX_RESPONSE) throw IOException("Response too large")
                    output.write(buffer, 0, n)
                }
                output.toString("UTF-8")
            }
        }
        return Response(code, body)
    }

    private fun readChunked(input: InputStream): String {
        val out = StringBuilder()
        while (true) {
            val sizeLine = readLine(input) ?: break
            val size = sizeLine.trim().substringBefore(';').toIntOrNull(16) ?: break
            if (size == 0) break
            if (size < 0 || size > MAX_RESPONSE - out.length) throw IOException("Response too large")
            val data = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val read = input.read(data, offset, size - offset)
                if (read <= 0) break
                offset += read
            }
            out.append(String(data, 0, offset, Charsets.UTF_8))
            readLine(input)
        }
        return out.toString()
    }

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte < 0) return if (builder.isEmpty()) null else builder.toString()
            if (byte == '\n'.code) break
            if (byte != '\r'.code) builder.append(byte.toChar())
        }
        return builder.toString()
    }

    private data class Response(val code: Int, val body: String)

    private fun factory(): SSLSocketFactory = pinnedFactory(fingerprint, identity)

    private companion object {
        const val MAX_RESPONSE = 4 * 1024 * 1024
        const val ALIAS = "localsend"
        const val CONNECT_TIMEOUT_MS = 8000
        const val READ_TIMEOUT_MS = 40000
        const val CONTENT_TYPE_JSON = "application/json"

        fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

        fun pinnedFactory(
            fingerprint: String,
            identity: SelfSignedCertificate.Identity? = null
        ): SSLSocketFactory {
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val certificate = chain?.firstOrNull()
                        ?: throw CertificateException("missing certificate")
                    if (!LocalSendFingerprint.matches(fingerprint, certificate)) {
                        throw CertificateException("fingerprint mismatch")
                    }
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val keyManagers = identity?.let { own ->
                arrayOf<javax.net.ssl.KeyManager>(object : javax.net.ssl.X509KeyManager {
                    private fun matchesRequest(keyType: String?, issuers: Array<out java.security.Principal>?): Boolean =
                        own.keyPair.private.algorithm.equals(keyType, ignoreCase = true) &&
                            (issuers.isNullOrEmpty() || issuers.any { it == own.certificate.issuerX500Principal })

                    override fun getClientAliases(
                        keyType: String?,
                        issuers: Array<out java.security.Principal>?
                    ): Array<String>? = if (matchesRequest(keyType, issuers)) arrayOf(ALIAS) else null

                    override fun chooseClientAlias(
                        keyType: Array<out String>?,
                        issuers: Array<out java.security.Principal>?,
                        socket: java.net.Socket?
                    ): String? = if (keyType?.any { matchesRequest(it, issuers) } == true) ALIAS else null

                    override fun getServerAliases(
                        keyType: String?,
                        issuers: Array<out java.security.Principal>?
                    ): Array<String>? = null

                    override fun chooseServerAlias(
                        keyType: String?,
                        issuers: Array<out java.security.Principal>?,
                        socket: java.net.Socket?
                    ): String? = null

                    override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
                        if (alias == ALIAS) arrayOf(own.certificate) else null

                    override fun getPrivateKey(alias: String?): java.security.PrivateKey? =
                        own.keyPair.private.takeIf { alias == ALIAS }

                })
            }
            val context = SSLContext.getInstance("TLS")
            context.init(keyManagers, arrayOf<TrustManager>(trust), SecureRandom())
            return context.socketFactory
        }
    }
}
