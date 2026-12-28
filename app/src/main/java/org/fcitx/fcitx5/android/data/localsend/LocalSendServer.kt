// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import timber.log.Timber

/**
 * Receives files from LocalSend clients.
 *
 * Implements the LocalSend v2 endpoints (`/info`, `/register`, `/prepare-upload`, `/upload`,
 * `/cancel`) over HTTPS with a self-signed certificate whose fingerprint is announced through
 * [LocalSendDiscovery]; peers pin that fingerprint instead of trusting a CA.
 */
class LocalSendServer(
    private val identity: SelfSignedCertificate.Identity,
    private val selfProvider: () -> LocalSendProtocol.Device,
    private val receivedDir: File,
    private val onPeerRegistered: (LocalSendProtocol.Device) -> Unit = {},
    private val onFileReceived: (File) -> Unit = {},
    private val onFilesReceived: (String, List<File>) -> Unit = { _, _ -> },
    private val onTextReceived: (String, String) -> Unit = { _, _ -> },
    private val confirm: (Incoming) -> Boolean = { false },
    private val onStored: (String, String, File) -> Unit = { _, _, _ -> },
    private val onReceiveProgress: (String, Long, Long, Boolean?) -> Unit = { _, _, _, _ -> },
) {
    data class Incoming(val host: String, val alias: String, val files: List<LocalSendProtocol.FileEntry>, val text: String? = null)

    private fun approved(request: Incoming) = runCatching { confirm(request) }.getOrDefault(false)

    private data class PendingFile(val entry: LocalSendProtocol.FileEntry, val token: String, val partial: File? = null,
        val offset: Long = 0, val checkpoint: File? = null)
    private data class Session(
        val id: String,
        val files: MutableMap<String, PendingFile>,
        val sender: LocalSendProtocol.Device,
        val received: MutableList<File> = mutableListOf(),
        @Volatile var cancelled: Boolean = false,
        var active: Int = 0,
        var updated: Long = System.nanoTime(),
    )

    private val running = AtomicBoolean(false)
    private val sessions = ConcurrentHashMap<String, Session>()
    private fun expireIdleSessions() {
        val now = System.nanoTime()
        sessions.forEach { (id, session) ->
            synchronized(session) {
                if (session.active == 0 && now - session.updated > 600_000_000_000L) sessions.remove(id, session)
            }
        }
    }
    @Volatile private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var clients = LocalSendConnections()

    val port: Int get() = serverSocket?.localPort ?: 0

    /** Starts listening; returns the bound port (53317 unless another LocalSend instance owns it). */
    @Synchronized
    fun start(preferredPort: Int = LocalSendProtocol.DEFAULT_PORT, bindAddress: InetAddress? = null): Int {
        if (!running.compareAndSet(false, true)) return port
        try {
            receivedDir.mkdirs()
            runCatching { LocalSendCheckpoint.prune(receivedDir) }
            val socket = runCatching { sslServerSocket(preferredPort, bindAddress) }
                .getOrElse { sslServerSocket(0, bindAddress) }
            serverSocket = socket
            val current = LocalSendConnections()
            clients = current
            acceptThread = thread(name = "localsend-server", isDaemon = true) { acceptLoop(socket, current) }
            return socket.localPort
        } catch (failure: Throwable) {
            // A failed bind must not leave running=true and return port zero on the next start.
            stop()
            throw failure
        }
    }

    @Synchronized
    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        clients.stop()
        acceptThread?.interrupt()
        acceptThread = null
        synchronized(sessions) {
            sessions.values.forEach { session ->
                session.files.values.forEach { if (it.checkpoint == null) it.partial?.delete() }
            }
            sessions.clear()
        }
    }

    private fun sslServerSocket(port: Int, bindAddress: InetAddress?): SSLServerSocket {
        val password = CharArray(0)
        val keyStore = identity.keyStore(password)
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, password)
        }
        val context = SSLContext.getInstance("TLS").apply {
            init(factory.keyManagers, null, java.security.SecureRandom())
        }
        return (context.serverSocketFactory.createServerSocket(port, 50, bindAddress) as SSLServerSocket).apply {
            wantClientAuth = true
            reuseAddress = true
        }
    }

    private fun acceptLoop(socket: ServerSocket, current: LocalSendConnections) {
        // This thread has no exception handler above it: an uncaught throwable on any thread
        // kills the whole IME process. Keep the loop alive instead, and stop when the socket
        // is closed by stop().
        try {
            while (running.get() && !current.stopped) {
                val client = runCatching { socket.accept() }.getOrNull()
                if (client == null) {
                    if (!running.get()) break
                    // A transient SSL accept failure must not turn into a hot loop.
                    runCatching { Thread.sleep(50) }
                    continue
                }
                if (!current.attach(client)) break
                thread(name = "localsend-conn", isDaemon = true) {
                    try {
                        handleConnection(client)
                    } finally {
                        current.detach(client)
                    }
                }
            }
        } catch (error: Throwable) {
            // Allow a later start() to rebind instead of leaving a dead server marked as running.
            synchronized(this) {
                if (current === clients) stop()
            }
            Timber.tag(TAG).w(error, "localsend accept loop stopped")
        }
    }

    /**
     * Handles one accepted connection. Visible for the JVM guard test: a peer that drops mid
     * handshake must never let its exception escape into the connection thread.
     */
    internal fun handleConnection(client: Socket) {
        // A peer that drops mid-handshake (or probes the port with plain HTTP) must never
        // take down the whole process: this thread has no exception handler above it, and
        // an uncaught throwable would kill the input method service.
        runCatching {
            client.use { connection ->
                connection.soTimeout = 30_000
                val input = BufferedInputStream(connection.getInputStream())
                val head = readHead(input) ?: return@use
                val request = LocalSendHttpParser.parseHead(head) ?: return@use respond(connection, 400, EMPTY_JSON)
                try {
                    route(connection, request, input)
                } catch (error: Exception) {
                    // Callback failures (file received, peer registered) used to be swallowed
                    // here; log them so they can be diagnosed without crashing the process.
                    Timber.tag(TAG).w(error, "localsend request failed: ${request.method} ${request.path}")
                    runCatching {
                        respond(connection, 500, "{\"message\":\"${escape(error.message ?: "error")}\"}")
                    }
                }
            }
        }.onFailure { error ->
            Timber.tag(TAG).d(error, "localsend connection failed")
        }
    }

    /**
     * Compatibility check for clients that used the receiver fingerprint as a query parameter.
     */
    private fun pinAllowed(request: LocalSendHttpParser.Request): Boolean {
        val pin = request.parameter("pin")?.takeIf { it.isNotBlank() } ?: return false
        val normalized = pin.replace(":", "").replace("-", "").lowercase(java.util.Locale.ROOT)
        return normalized == selfProvider().fingerprint.replace(":", "").lowercase(java.util.Locale.ROOT)
    }

    private fun route(connection: Socket, request: LocalSendHttpParser.Request, input: InputStream) {
        if (request.path != "${LocalSendProtocol.API_PREFIX}/upload" && request.contentLength !in 0L..4_194_304L) {
            respond(connection, 413, EMPTY_JSON)
            return
        }
        val path = request.path
        val prefix = LocalSendProtocol.API_PREFIX
        when {
            request.method == "GET" && path == "$prefix/info" ->
                respond(connection, 200, selfProvider().registerJson())

            request.method == "POST" && path == "$prefix/register" -> {
                val body = readBody(input, request.contentLength)
                val peer = LocalSendProtocol.Device.parse(
                    String(body, Charsets.UTF_8), connection.inetAddress?.hostAddress.orEmpty()
                )
                if (peer == null) {
                    respond(connection, 400, EMPTY_JSON)
                    return
                }
                onPeerRegistered(peer)
                respond(connection, 200, selfProvider().registerJson())
            }

            request.method == "POST" && path == "$prefix/prepare-upload" ->
                if (request.parameter("pin").isNullOrBlank() || pinAllowed(request)) prepareUpload(connection, request, input)
                else respond(connection, 403, EMPTY_JSON)

            request.method == "POST" && path in listOf("$prefix/upload", "$prefix/resume") -> upload(connection, request, input)

            request.method == "POST" && path == "$prefix/text" -> {
                val body = String(readBody(input, request.contentLength), Charsets.UTF_8)
                val packet = runCatching { MiniJson.parseObject(body) }.getOrNull()
                val text = packet?.get("text") as? String
                val alias = (packet?.get("info") as? Map<*, *>)?.get("alias") as? String
                val host = connection.inetAddress?.hostAddress.orEmpty()
                when {
                    text.isNullOrEmpty() -> respond(connection, 400, EMPTY_JSON)
                    text.toByteArray(Charsets.UTF_8).size > LocalSendProtocol.MAX_CLIPBOARD_BYTES ->
                        respond(connection, 413, EMPTY_JSON)
                    !approved(Incoming(host, alias.orEmpty(), emptyList(), text)) -> respond(connection, 403, EMPTY_JSON)
                    receiveText(text, host) -> respond(connection, 200, EMPTY_JSON)
                    else -> respond(connection, 500, EMPTY_JSON)
                }
            }
            request.method == "POST" && path == "$prefix/cancel" -> {
                readBody(input, request.contentLength)
                request.parameter("sessionId")?.let { id ->
                    sessions[id]?.let { session ->
                        if (connection.inetAddress?.hostAddress == session.sender.host) {
                            synchronized(sessions) {
                                if (sessions.remove(id, session)) {
                                    session.cancelled = true
                                    session.files.values.forEach { pending ->
                                        pending.partial?.let { LocalSendCheckpoint.discard(it) }
                                    }
                                }
                            }
                        }
                    }
                }
                respond(connection, 200, EMPTY_JSON)
            }

            else -> respond(connection, 404, EMPTY_JSON)
        }
    }

    private fun reportProgress(tag: String, bytes: Long, total: Long, success: Boolean?) {
        // The notification may disappear or lose permission while a file is being received.
        runCatching { onReceiveProgress(tag, bytes, total, success) }
    }

    private fun receiveText(text: String, host: String): Boolean {
        val tag = UUID.randomUUID().toString()
        val total = text.toByteArray(Charsets.UTF_8).size.toLong()
        reportProgress(tag, 0, total, null)
        val delivered = runCatching { onTextReceived(text, host) }.isSuccess
        reportProgress(tag, total, total, delivered)
        return delivered
    }

    private fun prepareUpload(connection: Socket, request: LocalSendHttpParser.Request, input: InputStream) {
        val body = if (request.contentLength > 0) readBody(input, request.contentLength)
        else request.parameter("body")?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val parsed = LocalSendProtocol.PrepareUploadRequest.parse(String(body, Charsets.UTF_8))
        if (parsed == null || parsed.files.isEmpty()) {
            respond(connection, 400, EMPTY_JSON)
            return
        }
        val entries = parsed.files.values.toList()
        if (entries.any { it.size !in 0L..MAX_TRANSFER_BYTES } || entries.sumOf { it.size } > MAX_TRANSFER_BYTES) {
            respond(connection, 413, EMPTY_JSON)
            return
        }
        val host = connection.inetAddress?.hostAddress.orEmpty()
        val sender = parsed.info.copy(host = host)
        val message = parsed.files.values.singleOrNull()?.takeIf {
            it.fileType == "text" || it.fileType.equals("text/plain", ignoreCase = true)
        }
        val preview = message?.preview
        if (message != null && preview != null &&
            message.size in 1..LocalSendProtocol.MAX_INLINE_MESSAGE_BYTES.toLong() &&
            preview.length <= LocalSendProtocol.MAX_INLINE_MESSAGE_BYTES &&
            preview.toByteArray(Charsets.UTF_8).size.toLong() == message.size
        ) {
            when {
                !approved(Incoming(host, sender.alias, emptyList(), preview)) -> respond(connection, 403, EMPTY_JSON)
                receiveText(preview, host) -> respond(connection, 204, "")
                else -> respond(connection, 500, EMPTY_JSON)
            }
            return
        }
        if (!approved(Incoming(host, sender.alias, entries))) {
            respond(connection, 403, EMPTY_JSON)
            return
        }
        val session = Session(UUID.randomUUID().toString(), ConcurrentHashMap(), sender)
        val checks = linkedMapOf<String, Any>()
        runCatching { LocalSendCheckpoint.prune(receivedDir) }
        parsed.files.forEach { (id, entry) ->
            val pending = PendingFile(entry, UUID.randomUUID().toString())
            val file = runCatching {
                LocalSendCheckpoint.path(receivedDir, identity.fingerprint, sender.fingerprint, entry)
            }.getOrNull()
            session.files[id] = if (file == null || !LocalSendCheckpoint.claim(file)) pending
            else try {
                val offset = file.length()
                val prefix = if (offset in 1 until entry.size)
                    runCatching { LocalSendCheckpoint.prefix(file, offset) }.getOrNull() else null
                if (prefix == null) pending.copy(checkpoint = file)
                else {
                    checks[id] = mapOf("offset" to offset, "prefix" to prefix)
                    pending.copy(partial = file, offset = offset, checkpoint = file)
                }
            } finally {
                LocalSendCheckpoint.release(file)
            }
        }
        expireIdleSessions()
        synchronized(sessions) {
            // Approval can outlive the socket when the receiver is disabled during the dialog.
            if (connection.isClosed) return
            sessions[session.id] = session
        }
        // 官方 LocalSend 规范：files 是「fileId -> token 字符串」。
        val filesJson = session.files.entries.joinToString(",") { (id, pending) ->
            "\"${escape(id)}\":\"${escape(pending.token)}\""
        }
        val extra = if (checks.isEmpty()) "" else ",\"seeseaCheckpoints\":" + MiniJson.write(checks)
        respond(connection, 200, "{\"seeseaResume\":true,\"sessionId\":\"${session.id}\",\"files\":{$filesJson}$extra}")
    }

    private fun upload(connection: Socket, request: LocalSendHttpParser.Request, input: InputStream) {
        val sessionId = request.parameter("sessionId")
        val fileId = request.parameter("fileId")
        val token = request.parameter("token")
        expireIdleSessions()
        val session = sessionId?.let { sessions[it] }
        val pending = fileId?.let { session?.files?.get(it) }
        if (fileId == null || session == null || pending == null || token != pending.token ||
            connection.inetAddress?.hostAddress != session.sender.host) {
            respond(connection, 403, EMPTY_JSON)
            return
        }
        if (request.path.endsWith("/resume")) return respond(connection, 200, pending.offset.toString())
        val restart = pending.checkpoint != null && request.parameter("offset") == "0"
        if (!restart && request.parameter("offset") != pending.offset.toString() &&
            (pending.offset > 0 || request.parameter("offset") != null))
            return respond(connection, 403, EMPTY_JSON)
        val claimed = synchronized(session) {
            if (sessions[session.id] !== session || !session.files.remove(fileId, pending)) false
            else {
                session.active++
                true
            }
        }
        if (!claimed) return respond(connection, 403, EMPTY_JSON)
        try {
            val file = pending.checkpoint
            if (file != null && !LocalSendCheckpoint.claim(file)) return respond(connection, 409, EMPTY_JSON)
            try {
                if (file != null) {
                    if (file.canonicalFile != file) return respond(connection, 403, EMPTY_JSON)
                    if (restart && file.exists() && !file.delete()) return respond(connection, 500, EMPTY_JSON)
                    if (!restart && file.length() != pending.offset) return respond(connection, 409, EMPTY_JSON)
                }
                receiveUpload(connection, request, input, session, fileId,
                    if (restart) pending.copy(partial = null, offset = 0) else pending)
            } finally {
                if (file != null) LocalSendCheckpoint.release(file)
            }
        } finally {
            val completed = synchronized(session) {
                session.active--
                session.updated = System.nanoTime()
                if (session.active == 0 && session.files.isEmpty() && sessions.remove(session.id, session))
                    session.received.toList() else emptyList()
            }
            if (completed.isNotEmpty()) runCatching { onFilesReceived(session.id, completed) }
        }
    }

    private fun receiveUpload(
        connection: Socket, request: LocalSendHttpParser.Request, input: InputStream,
        session: Session, fileId: String, pending: PendingFile
    ) {
        val sessionId = session.id
        if (request.contentLength != pending.entry.size - pending.offset || pending.entry.size > MAX_TRANSFER_BYTES) {
            pending.partial?.delete()
            respond(connection, 413, "{\"message\":\"file too large\"}")
            return
        }
        val targetDir = receivedDir
        targetDir.mkdirs()
        val declared = pending.entry.sha256?.takeIf { it.isNotBlank() }
        val digest = declared?.let { java.security.MessageDigest.getInstance("SHA-256") }
        val tag = "$sessionId/$fileId"
        val total = pending.entry.size
        var received = pending.offset
        var transferred = false
        val target: File
        var temp: File? = null
        // Returning respond(...) inside try flushes the reply before finally runs.
        // Finish discarding bad bytes first. A resumable partial has already been
        // handed to the session and cleared from temp, so keep it for retry.
        fun reject(code: Int) {
            temp?.let {
                if (!it.delete() && it.exists()) throw IOException("Cannot remove rejected upload")
                temp = null
            }
            respond(connection, code, EMPTY_JSON)
        }
        var lastUpdate = System.nanoTime()
        reportProgress(tag, received, total, null)
        try {
            val staged = pending.partial ?: pending.checkpoint ?: File.createTempFile("incoming-", ".part", targetDir)
            temp = staged
            val free = targetDir.usableSpace
            if (free in 1L until (total - pending.offset)) return reject(507)
            if (staged.length() != pending.offset) return reject(400)
            if (pending.offset > 0 && digest != null) staged.inputStream().use { prefix ->
                val bytes = ByteArray(65536)
                while (true) {
                    val n = prefix.read(bytes)
                    if (n < 0) break
                    digest.update(bytes, 0, n)
                }
            }
            // Android TLS often delivers one small record per read. Coalesce the records
            // into sequential storage writes while retaining cancellation at each read.
            val large = total - received >= 1024L * 1024
            val writeBuffer = if (large) 256 * 1024 else 8192
            BufferedOutputStream(java.io.FileOutputStream(staged, true), writeBuffer).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (received < total && sessions[session.id] === session) {
                    val want = minOf(buffer.size.toLong(), total - received).toInt()
                    val read = try { input.read(buffer, 0, want) } catch (_: java.io.IOException) { -1 }
                    if (read <= 0) break
                    digest?.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                    received += read
                    val now = System.nanoTime()
                    if (received == total || now - lastUpdate >= 250_000_000) {
                        lastUpdate = now
                        reportProgress(tag, received, total, null)
                    }
                }
            }
            if (request.parameter("offset") == pending.offset.toString() &&
                declared?.length == 64 && received > 0 && received < total && staged.length() == received) {
                synchronized(sessions) {
                    if (pending.checkpoint != null && !session.cancelled) temp = null
                    if (running.get() && sessions[session.id] === session) {
                        val retry = pending.copy(partial = staged, offset = received)
                        session.files[fileId] = retry
                        temp = null
                        recoveryTimer.schedule(object : java.util.TimerTask() {
                            override fun run() {
                                if (session.files.remove(fileId, retry) && retry.checkpoint == null) staged.delete()
                            }
                        }, 45_000L)
                    }
                }
                return reject(500)
            }
            if (digest != null && !LocalSendFingerprint.hex(digest.digest()).equals(declared, true)) {
                return reject(400)
            }
            if (received != total || staged.length() != total) return reject(500)
            // Serialize publication with cancellation and other uploads to this private directory.
            target = synchronized(sessions) {
                if (!running.get() || connection.isClosed || sessions[session.id] !== session) null
                else {
                    val destination = uniqueTarget(targetDir, pending.entry.fileName)
                    if (!isWithinBrowseRoot(targetDir.canonicalFile, destination.canonicalFile)) null
                    else destination.takeIf { staged.renameTo(it) }
                }
            } ?: return reject(500)
            transferred = true
        } finally {
            if (!transferred) temp?.delete()
            reportProgress(tag, received, total, transferred)
        }
        synchronized(session) { session.received.add(target) }
        // A verified local file is durable. A slow public Downloads copy must not time out the peer.
        try {
            respond(connection, 200, "{\"sessionId\":\"${session.id}\"}")
        } finally {
            runCatching { onStored(session.id, session.sender.alias, target) }
            runCatching { onFileReceived(target) }
        }
    }

    private fun readHead(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte < 0) return builder.toString().takeIf { it.isNotEmpty() }
            builder.append(byte.toChar())
            if (builder.endsWith("\r\n\r\n")) return builder.toString()
            if (builder.endsWith("\n\n")) return builder.toString()
            if (builder.length > MAX_HEAD) return null
        }
    }

    private fun readBody(input: InputStream, length: Long): ByteArray {
        if (length <= 0) return ByteArray(0)
        val body = ByteArray(length.toInt())
        var offset = 0
        while (offset < body.size) {
            val read = input.read(body, offset, body.size - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == body.size) body else body.copyOf(offset)
    }

    private fun respond(connection: Socket, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            413 -> "Payload Too Large"
            500 -> "Internal Server Error"
            507 -> "Insufficient Storage"
            else -> "OK"
        }
        val output: OutputStream = BufferedOutputStream(connection.getOutputStream())
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        output.write(head)
        if (bytes.isNotEmpty()) output.write(bytes)
        output.flush()
    }

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        private val recoveryTimer by lazy { java.util.Timer("localsend-recovery", true) }
        /** Reserve space for collision suffixes on filesystems with 255-byte components. */
        internal fun uniqueTarget(dir: File, fileName: String): File {
            val safe = buildString {
                for (c in fileName) append(if (c == '/' || c == '\\' || c.isISOControl()) '_' else c)
            }.trim().trimEnd('.', ' ').ifEmpty { "received.bin" }
            val dot = safe.lastIndexOf('.')
            val suffix = if (dot > 0 && safe.length - dot <= 32) safe.substring(dot) else ""
            val bytes = safe.removeSuffix(suffix).toByteArray()
            var length = minOf(bytes.size, 240 - suffix.toByteArray().size)
            // If the first excluded byte is a UTF-8 continuation, drop the partial character.
            while (length < bytes.size && length > 0 && (bytes[length].toInt() and 0xc0) == 0x80) length--
            val stem = String(bytes, 0, length, Charsets.UTF_8).trimEnd('.', ' ').ifEmpty { "received" }
            var candidate = File(dir, stem + suffix)
            var index = 1
            while (candidate.exists()) candidate = File(dir, "$stem (${index++})$suffix")
            return candidate
        }

        private const val TAG = "LocalSendServer"
        private const val MAX_HEAD = 16 * 1024

        /** 单个传输上限 2 GiB；超过直接 413，避免附近设备写满存储。 */
        private const val MAX_TRANSFER_BYTES = LocalSendProtocol.SESSION_BYTES
        private const val EMPTY_JSON = "{}"

        /** Both paths must already be canonical. A sibling with the same name prefix is outside. */
        internal fun isWithinBrowseRoot(root: File, target: File): Boolean {
            if (target == root) return true
            val prefix = if (root.path.endsWith(File.separator)) root.path else root.path + File.separator
            return target.path.startsWith(prefix)
        }
    }
}
