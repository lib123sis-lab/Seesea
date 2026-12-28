// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.InetAddress
import java.io.File

/**
 * JVM guard test for the LocalSend connection handler.
 *
 * A peer that drops mid handshake (Broken pipe / SSLHandshakeException / EOFException) must not
 * throw out of the connection thread: there is no exception handler above that thread on Android,
 * so an escaping throwable kills the whole input method process.
 */
class LocalSendServerGuardTest {

    @get:Rule val temporary = TemporaryFolder()

    @Test fun repeatedStartsAndRestartsKeepOneLiveListener() {
        val server = newServer()
        val loopback = InetAddress.getByName("127.0.0.1")
        try {
            repeat(3) {
                val port = server.start(0, loopback)
                assertTrue(port > 0)
                assertEquals(port, server.start(0, loopback))
                Socket(loopback, port).use { assertTrue(it.isConnected) }
                server.stop()
                assertEquals(0, server.port)
            }
        } finally {
            server.stop()
        }
    }

    @Test fun duplicateUnicodePhotosRetainTheirExtensionAndNeverSplitAnEmoji() {
        val name = "海".repeat(78) + "🌕" + "山".repeat(18) + ".jpg"
        val first = LocalSendServer.uniqueTarget(temporary.root, name)
        assertEquals("海".repeat(78) + ".jpg", first.name)
        assertTrue(first.createNewFile())
        val second = LocalSendServer.uniqueTarget(temporary.root, name)
        assertEquals("海".repeat(78) + " (1).jpg", second.name)
        assertTrue(second.name.toByteArray().size <= 255)
        assertEquals("received.bin", LocalSendServer.uniqueTarget(temporary.root, "..").name)
    }

    @Test
    fun canonicalBrowseBoundaryAcceptsRootAndChildrenButRejectsPrefixSibling() {
        val root = File(temporary.root, "synthetic-root").apply { check(mkdir()) }.canonicalFile
        val inside = File(root, "child").apply { check(mkdir()) }.canonicalFile
        val sibling = File(temporary.root, "synthetic-root-suffix").apply { check(mkdir()) }.canonicalFile
        assertTrue(LocalSendServer.isWithinBrowseRoot(root, root))
        assertTrue(LocalSendServer.isWithinBrowseRoot(root, inside))
        assertFalse(LocalSendServer.isWithinBrowseRoot(root, sibling))
    }

    @Test
    fun syntheticRegisterUsesTheConnectedPeerAddress() {
        var peer: LocalSendProtocol.Device? = null
        val server = newServer { peer = it }
        val body = """{"alias":"synthetic","fingerprint":"11","host":"203.0.113.2"}"""
        val request = "POST /api/localsend/v2/register HTTP/1.1\r\n" +
            "Host: synthetic\r\nContent-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n\r\n$body"
        val output = ByteArrayOutputStream()
        val address = InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1))
        server.handleConnection(FakeSocket(ByteArrayInputStream(request.toByteArray(Charsets.UTF_8)), output, address))
        assertTrue(output.toString(Charsets.UTF_8.name()).startsWith("HTTP/1.1 200"))
        assertEquals("192.0.2.1", peer?.host)
        assertEquals("synthetic", peer?.alias)
    }

    @Test
    fun brokenInputDoesNotEscapeConnectionHandler() {
        val server = newServer()
        val socket = FakeSocket(input = BrokenPipeInputStream())

        // Must return normally: handleConnection wraps the whole exchange in runCatching.
        server.handleConnection(socket)
    }

    @Test
    fun unknownRouteStillAnswersNotFound() {
        val server = newServer()
        val body = "GET /api/localsend/v2/does-not-exist HTTP/1.1\r\nHost: test\r\n\r\n"
        val output = ByteArrayOutputStream()
        val socket = FakeSocket(ByteArrayInputStream(body.toByteArray()), output)

        server.handleConnection(socket)

        val response = output.toString(Charsets.UTF_8.name())
        assertTrue("unexpected response: $response", response.startsWith("HTTP/1.1 404 Not Found"))
    }

    @Test
    fun interruptedLargeFileCleansUpAndNextRequestSucceeds() {
        val identity = SelfSignedCertificate.generate("interrupt-test")
        val root = temporary.newFolder("interrupted")
        var port = 0
        fun device() = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, port, "https", host = "127.0.0.1")
        val finished = java.util.concurrent.LinkedBlockingQueue<Boolean>()
        val stored = java.util.concurrent.LinkedBlockingQueue<Pair<String, String>>()
        val server = LocalSendServer(identity, ::device, root,
            confirm = { Thread.sleep(150); true },
            onStored = { _, sender, file -> stored.offer(sender to file.name) },
            onReceiveProgress = { _, _, _, done -> if (done != null) finished.offer(done) })
        try {
            port = server.start(0, InetAddress.getByName("127.0.0.1"))
            val client = LocalSendClient("127.0.0.1", port, "https", identity.fingerprint)
            val source = temporary.newFile("旅行 照片.jpg").apply { writeBytes(ByteArray(2500000) { it.toByte() }) }
            val file = LocalSendProtocol.FileEntry("f", source.name, source.length())
            fun send(progress: (Long) -> Unit) {
                val prepared = client.prepareUpload(LocalSendProtocol.PrepareUploadRequest(device(), mapOf(file.id to file)))
                client.upload(prepared.sessionId, file.id, prepared.fileTokens.getValue(file.id), source, progress)
            }
            assertThrows(IOException::class.java) { send { throw IOException("cancel") } }
            assertEquals(false, finished.poll(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(root.list().orEmpty().isEmpty())
            assertTrue(stored.isEmpty())
            send {}
            assertEquals("fixture" to source.name, stored.poll(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(true, finished.poll(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(source.readBytes().contentEquals(root.listFiles()!!.single().readBytes()))
        } finally {
            server.stop()
        }
    }

    @Test fun checkpointAllowsRoundedWritesButStillExpiresAfter24Hours() {
        val root = temporary.newFolder("rounded-write")
        val sender = LocalSendFingerprint.generate()
        val receiver = LocalSendFingerprint.generate()
        val entry = LocalSendProtocol.FileEntry("f", "example.bin", LocalSendCheckpoint.MIN_BYTES,
            sha256 = LocalSendFingerprint.generate(), resumeKey = LocalSendFingerprint.generate())
        val stage = requireNotNull(LocalSendCheckpoint.path(root, receiver, sender, entry))
        stage.writeBytes(byteArrayOf(42))
        val written = stage.lastModified()
        // Advance the reference clock, never rely on the host volume's timestamp precision.
        LocalSendCheckpoint.prune(root, written - 2_000L)
        assertTrue(stage.exists())
        val deadline = written + 86_400_000L
        LocalSendCheckpoint.prune(root, deadline)
        assertTrue(stage.exists())
        LocalSendCheckpoint.prune(root, deadline + 1)
        assertFalse(stage.exists())

        stage.writeBytes(byteArrayOf(42))
        LocalSendCheckpoint.prune(root, stage.lastModified() - 2_001L)
        assertFalse(stage.exists())
    }

    @Test
    fun restartRequiresNewApprovalAndMatchesIdentityContentAndPrefix() {
        val identity = SelfSignedCertificate.generate("restart")
        val root = temporary.newFolder("received")
        val source = temporary.newFile("restart.bin").apply { writeBytes(ByteArray(2500000) { it.toByte() }) }
        val secret = LocalSendFingerprint.generate()
        val hash = LocalSendFingerprint.ofDer(source.readBytes())
        val key = LocalSendCheckpoint.capability(secret, identity.fingerprint, hash)
        val entry = LocalSendProtocol.FileEntry("f", source.name, source.length(), sha256 = hash, resumeKey = key)
        var port = 0
        var approvals = 0
        fun device() = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, port, "https", host = "127.0.0.1")
        fun server() = LocalSendServer(identity, ::device, root, confirm = { approvals++; true }).also {
            port = it.start(0, InetAddress.getByName("127.0.0.1"))
        }
        val stage = requireNotNull(LocalSendCheckpoint.path(root, identity.fingerprint, identity.fingerprint, entry))
        val first = server()
        try {
            val client = LocalSendClient("127.0.0.1", port, "https", identity.fingerprint)
            val upload = client.prepareUpload(LocalSendProtocol.PrepareUploadRequest(device(), mapOf("f" to entry)))
            var interrupted = false
            assertThrows(IOException::class.java) {
                client.uploadApproved(upload.sessionId, "f", upload.fileTokens.getValue("f"), source, true,
                    { interrupted }) { bytes ->
                    if (bytes >= 800000L) {
                        interrupted = true
                        throw IOException("process gone")
                    }
                }
            }
            for (i in 1..100) {
                if (stage.length() > 0) break
                Thread.sleep(20)
            }
        } finally {
            first.stop()
        }
        val second = server()
        try {
            val offset = stage.length()
            assertTrue(offset in 1 until entry.size)
            assertFalse(stage == LocalSendCheckpoint.path(root, identity.fingerprint, LocalSendFingerprint.generate(), entry))
            assertFalse(stage == LocalSendCheckpoint.path(root, identity.fingerprint, identity.fingerprint,
                entry.copy(resumeKey = LocalSendFingerprint.generate())))
            assertFalse(stage == LocalSendCheckpoint.path(root, identity.fingerprint, identity.fingerprint,
                entry.copy(sha256 = LocalSendFingerprint.generate())))
            fun retry(): Long {
                var firstReport = 0L
                val result = LocalSendSender.send(device(), device(), listOf(source), resumeSecret = secret,
                    onProgress = { _, done, _ -> if (firstReport == 0L) firstReport = done })
                assertEquals(result.failure?.message, 1, result.sent)
                assertFalse(stage.exists())
                return firstReport
            }
            assertTrue(retry() > offset)
            assertEquals(2, approvals)
            assertArrayEquals(source.readBytes(), File(root, source.name).readBytes())
            stage.writeBytes(ByteArray(800000))
            assertTrue(retry() in 1L..799999L)
            assertArrayEquals(source.readBytes(), File(root, "restart (1).bin").readBytes())
            stage.writeBytes(ByteArray(64))
            LocalSendCheckpoint.prune(root, System.currentTimeMillis() + 86_500_000L)
            assertFalse(stage.exists())
            assertTrue(File(root, source.name).exists())
        } finally {
            second.stop()
        }
    }

    @Test
    fun twoInterruptionsResumeWithinOneApprovalAndPreserveNamesake() {
        val identity = SelfSignedCertificate.generate("resume-test")
        val root = temporary.newFolder("resume")
        val existing = File(root, "photo.jpg").apply { writeText("original") }
        val source = temporary.newFile("photo.jpg").apply { writeBytes(ByteArray(2500000) { it.toByte() }) }
        var port = 0
        fun device() = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, port, "https", host = "127.0.0.1")
        val server = LocalSendServer(identity, ::device, root, confirm = { true })
        try {
            port = server.start(0, InetAddress.getByName("127.0.0.1"))
            val client = LocalSendClient("127.0.0.1", port, "https", identity.fingerprint)
            val hash = LocalSendFingerprint.hex(java.security.MessageDigest.getInstance("SHA-256").digest(source.readBytes()))
            val file = LocalSendProtocol.FileEntry("f", source.name, source.length(), sha256 = hash)
            val prepared = client.prepareUpload(LocalSendProtocol.PrepareUploadRequest(device(), mapOf(file.id to file)))
            var failures = 0
            client.uploadApproved(prepared.sessionId, file.id, prepared.fileTokens.getValue(file.id),
                source, true, { false }) { sent ->
                if (failures < 2 && sent >= (failures + 1) * 500000L) {
                    failures++
                    throw IOException("interrupted")
                }
            }
            assertEquals(2, failures)
            assertEquals("original", existing.readText())
            assertTrue(source.readBytes().contentEquals(File(root, "photo (1).jpg").readBytes()))
        } finally {
            server.stop()
        }
    }

    @Test
    fun fileCreatedDuringUploadIsPreserved() {
        val identity = SelfSignedCertificate.generate("collision-test")
        val root = temporary.newFolder("collision")
        val source = temporary.newFile("photo.jpg").apply { writeText("new") }
        val existing = File(root, source.name)
        var port = 0
        fun device() = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, port, "https", host = "127.0.0.1")
        val server = LocalSendServer(identity, ::device, root, confirm = { true },
            onReceiveProgress = { _, received, total, done ->
                if (received == total && done == null) existing.writeText("original")
            })
        try {
            port = server.start(0, InetAddress.getByName("127.0.0.1"))
            val client = LocalSendClient("127.0.0.1", port, "https", identity.fingerprint)
            val file = LocalSendProtocol.FileEntry("f", source.name, source.length())
            val prepared = client.prepareUpload(LocalSendProtocol.PrepareUploadRequest(device(), mapOf(file.id to file)))
            client.upload(prepared.sessionId, file.id, prepared.fileTokens.getValue(file.id), source) {}
            assertEquals("original", existing.readText())
            assertEquals("new", File(root, "photo (1).jpg").readText())
            assertEquals(2, root.list()!!.size)
        } finally {
            server.stop()
        }
    }

    @Test
    fun approvalPrecedesTokensAndClipboardAndHashMismatchCannotCommit() {
        val identity = SelfSignedCertificate.generate("approval-test")
        val root = temporary.newFolder("accepted")
        var port = 0
        fun device() = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, port, "https", host = "127.0.0.1")
        val accept = java.util.concurrent.atomic.AtomicBoolean(false)
        val prompts = java.util.concurrent.LinkedBlockingQueue<LocalSendServer.Incoming>()
        val clipboard = java.util.concurrent.LinkedBlockingQueue<String>()
        val server = LocalSendServer(identity, ::device, root,
            confirm = { prompts.add(it); accept.get() },
            onTextReceived = { text, _ -> clipboard.add(text) })
        try {
            port = server.start(0, InetAddress.getByName("127.0.0.1"))
            val client = LocalSendClient("127.0.0.1", port, "https", identity.fingerprint)
            val source = temporary.newFile("proof.txt").apply { writeText("abc") }
            val file = LocalSendProtocol.FileEntry("f", source.name, source.length(), sha256 = "0".repeat(64))
            fun request(entry: LocalSendProtocol.FileEntry) =
                LocalSendProtocol.PrepareUploadRequest(device(), mapOf(entry.id to entry))
            fun rejected(action: () -> Unit) {
                assertTrue(assertThrows(IOException::class.java) { action() }.message.orEmpty().contains("403"))
            }
            rejected { client.sendText("private") }
            rejected { client.prepareUpload(request(file.copy(fileType = "text/plain", preview = "abc"))) }
            rejected { client.prepareUpload(request(file)) }
            assertEquals(listOf("private", "abc", null), prompts.map { it.text })
            assertTrue(clipboard.isEmpty())
            assertTrue(root.list().orEmpty().isEmpty())
            accept.set(true)
            val prepared = client.prepareUpload(request(file))
            fun upload() = client.upload(prepared.sessionId, file.id, prepared.fileTokens.getValue(file.id), source) {}
            assertTrue(assertThrows(IOException::class.java) { upload() }.message.orEmpty().contains("400"))
            rejected { upload() }
            assertTrue(root.list().orEmpty().isEmpty())
            val clipboardValue = "你好 🌊\n\"quoted\""
            client.sendText(clipboardValue, device())
            assertEquals(clipboardValue, clipboard.poll())
            assertEquals("fixture", prompts.last().alias)
            assertTrue(root.list().orEmpty().isEmpty())
            val tooLarge = "x".repeat(LocalSendProtocol.MAX_CLIPBOARD_BYTES + 1)
            assertTrue(runCatching { client.sendText(tooLarge, device()) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(clipboard.isEmpty())
        } finally {
            server.stop()
        }
    }

    @Test fun failedUploadHasNoStagedFileWhenTheFirstResponseBytesAreWritten() {
        val identity = SelfSignedCertificate.generate("rejected-upload")
        val root = temporary.newFolder("no-partial")
        val host = InetAddress.getByName("127.0.0.1")
        val device = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, 53317, "https", host = host.hostAddress.orEmpty())
        val server = LocalSendServer(identity, { device }, root, confirm = { true })
        fun post(path: String, body: String, reply: ByteArrayOutputStream): String {
            val head = "POST ${LocalSendProtocol.API_PREFIX}/$path HTTP/1.1\r\nHost: fixture\r\n" +
                "Content-Length: ${body.toByteArray().size}\r\n\r\n"
            server.handleConnection(FakeSocket(ByteArrayInputStream((head + body).toByteArray()), reply, host))
            return reply.toString("UTF-8")
        }
        val entry = LocalSendProtocol.FileEntry("f", "proof.txt", 3L, sha256 = "0".repeat(64))
        val request = LocalSendProtocol.PrepareUploadRequest(device, mapOf("f" to entry))
        val prepared = post("prepare-upload", request.json(), ByteArrayOutputStream())
        val approved = requireNotNull(LocalSendProtocol.PrepareUploadResponse.parse(prepared.substringAfter("\r\n\r\n")))
        var atReply: List<String>? = null
        val output = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, off: Int, len: Int) {
                if (atReply == null) atReply = root.list()?.toList()
                super.write(bytes, off, len)
            }
        }
        val path = "upload?sessionId=${approved.sessionId}&fileId=f&token=${approved.fileTokens.getValue("f")}"
        assertTrue(post(path, "abc", output).startsWith("HTTP/1.1 400"))
        assertEquals(emptyList<String>(), atReply)
    }

    @Test fun desktopApprovalTimeoutIsTerminalForTextAndOneWholeBatch() {
        val receiver = SelfSignedCertificate.generate("desktop-timeout")
        val password = CharArray(0)
        val keys = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(receiver.keyStore(password), password) }
        val tls = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            tls.serverSocketFactory.createServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 5000
                val requests = worker.submit<List<String>> {
                    List(2) {
                        server.accept().use { connection ->
                            connection.soTimeout = 5000
                            val input = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                            val head = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }
                                .joinToString("\r\n")
                            val request = requireNotNull(LocalSendHttpParser.parseHead(head))
                            assertEquals("90", request.headers["x-seesea-confirm"])
                            repeat(request.contentLength.toInt()) { check(input.read() >= 0) }
                            connection.getOutputStream().apply {
                                write("HTTP/1.1 408 Request Timeout\r\nContent-Length: 0\r\n\r\n".toByteArray())
                                flush()
                            }
                            request.path.substringAfterLast('/')
                        }
                    }
                }
                val peer = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic",
                    "desktop", receiver.fingerprint, server.localPort, "https", host = "127.0.0.1")
                val client = LocalSendClient(peer.host, peer.port, peer.protocol, peer.fingerprint)
                assertEquals(408, assertThrows(LocalSendClient.ApprovalFailure::class.java) {
                    client.sendText("文字", peer)
                }.status)
                val files = List(3) { temporary.newFile("sample-$it.jpg").apply { writeText("test") } }
                assertEquals(408, assertThrows(LocalSendClient.ApprovalFailure::class.java) {
                    LocalSendSender.send(peer, peer, files, onProgress = { _, _, _ -> error("unexpected upload") })
                }.status)
                assertEquals(listOf("text", "prepare-upload"), requests.get(5, java.util.concurrent.TimeUnit.SECONDS))
            }
        } finally {
            worker.shutdownNow()
        }
    }

    @Test fun staleProgressAndNotificationObserversCannotAbortUploads() {
        val identity = SelfSignedCertificate.generate("detached")
        val root = temporary.newFolder("offline-ui")
        var port = 0
        fun device() = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, port, "https", host = "127.0.0.1")
        val server = LocalSendServer(identity, ::device, root, confirm = { true },
            onReceiveProgress = { _, _, _, _ -> error("detached") },
            onFileReceived = { error("detached") }, onFilesReceived = { _, _ -> error("detached") })
        try {
            port = server.start(0, InetAddress.getByName("127.0.0.1"))
            val first = temporary.newFile("payload.bin").apply { writeText("test") }
            val sent = LocalSendSender.send(device(), device(), listOf(first))
            assertEquals(1, sent.sent)
            assertEquals("test", root.walk().single { it.name == first.name }.readText())
        } finally {
            server.stop()
        }
    }

    @Test fun missingStagedFileDoesNotAbortOtherFilesOrShiftProgress() {
        val identity = SelfSignedCertificate.generate("staging-test")
        val root = temporary.newFolder("batch")
        var port = 0
        fun device() = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, "synthetic", "tablet",
            identity.fingerprint, port, "https", host = "127.0.0.1")
        val offers = java.util.concurrent.LinkedBlockingQueue<LocalSendServer.Incoming>()
        val server = LocalSendServer(identity, ::device, root, confirm = { offers.add(it) })
        try {
            port = server.start(0, InetAddress.getByName("127.0.0.1"))
            val missing = temporary.root.resolve("gone.jpg")
            val first = temporary.newFile("send-1712345678900-照片.jpg").apply { writeText("a") }
            val last = temporary.newFile("send-1712345678901-照片.jpg").apply { writeText("b") }
            val progress = mutableListOf<Int>()
            val sent = LocalSendSender.send(device(), device(), listOf(first, missing, last),
                onProgress = { index, _, _ -> progress.add(index) })
            assertEquals(2, sent.sent)
            assertEquals(1, sent.failed)
            assertEquals(listOf(0, 2), progress)
            assertEquals(LocalSendSender.FileStatus.FAILED, sent.files[1].status)
            assertEquals(listOf("照片.jpg", "照片.jpg"), offers.remove().files.map { it.fileName })
            assertEquals(setOf("a", "b"), root.listFiles()!!.map { it.readText() }.toSet())
            val empty = LocalSendSender.send(device(), device(), listOf(missing))
            assertEquals(1, empty.failed)
            assertTrue(offers.isEmpty())
        } finally {
            server.stop()
        }
    }

    @Test
    fun currentPeersExchangeFilesOverPinnedTlsInBothDirections() {
        val identityA = SelfSignedCertificate.generate("localsend-peer-a")
        val identityB = SelfSignedCertificate.generate("localsend-peer-b")
        val outputA = temporary.newFolder("receiver-a")
        val outputB = temporary.newFolder("receiver-b")
        var portA = 0
        var portB = 0
        fun device(identity: SelfSignedCertificate.Identity, port: Int) = LocalSendProtocol.Device(
            alias = "synthetic peer",
            version = LocalSendProtocol.PROTOCOL_VERSION,
            deviceModel = "jvm",
            deviceType = "mobile",
            fingerprint = identity.fingerprint,
            port = port,
            protocol = "https",
            host = "127.0.0.1",
            announce = false
        )
        val serverA = LocalSendServer(identityA, { device(identityA, portA) }, outputA, confirm = { true })
        val incomingText = java.util.concurrent.LinkedBlockingQueue<String>()
        val receiving = java.util.concurrent.LinkedBlockingQueue<Triple<Long, Long, Boolean?>>()
        val serverB = LocalSendServer(
            identityB, { device(identityB, portB) }, outputB,
            confirm = { true },
            onTextReceived = { text, _ -> incomingText.add(text) },
            onReceiveProgress = { _, bytes, total, success -> receiving.add(Triple(bytes, total, success)) },
        )
        try {
            portA = serverA.start(0)
            portB = serverB.start(0)
            val peerA = device(identityA, portA)
            val peerB = device(identityB, portB)
            val first = temporary.newFile("first.bin").apply { writeBytes(byteArrayOf(1, 2, 17)) }
            val second = temporary.newFile("second.bin").apply { writeBytes(byteArrayOf(42, 0, 66)) }

            assertThrows(IOException::class.java) {
                LocalSendSender.send(peerB.copy(fingerprint = peerA.fingerprint), peerA, listOf(first), identity = identityA)
            }
            assertTrue(outputB.list().orEmpty().isEmpty())
            assertEquals(LocalSendSender.Result(1, 0, false),
                LocalSendSender.send(peerB, peerA, listOf(first), identity = identityA))
            assertEquals(LocalSendSender.Result(1, 0, false),
                LocalSendSender.send(peerA, peerB, listOf(second), identity = identityB))
            assertArrayEquals(first.readBytes(), outputB.resolve(first.name).readBytes())
            assertArrayEquals(second.readBytes(), outputA.resolve(second.name).readBytes())
            assertEquals(Triple(0L, first.length(), null), receiving.poll())
            assertEquals(Triple(first.length(), first.length(), null), receiving.poll())
            assertEquals(Triple(first.length(), first.length(), true), receiving.poll())

            val text = "剪贴板 clipboard"
            val clip = temporary.newFile("clipboard.txt").apply { writeText(text, Charsets.UTF_8) }
            assertEquals(LocalSendSender.Result(1, 0, false),
                LocalSendSender.send(peerB, peerA, listOf(clip), identity = identityA, textPreview = text))
            assertEquals(text, incomingText.poll())
            assertFalse(outputB.resolve(clip.name).exists())
            assertEquals(Triple(0L, clip.length(), null), receiving.poll())
            assertEquals(Triple(clip.length(), clip.length(), true), receiving.poll())

            assertEquals(LocalSendSender.Result(1, 0, false),
                LocalSendSender.send(peerB, peerA, listOf(clip), identity = identityA))
            assertArrayEquals(clip.readBytes(), outputB.resolve(clip.name).readBytes())
            assertTrue(incomingText.isEmpty())
        } finally {
            serverA.stop()
            serverB.stop()
        }
    }

    @Test
    fun clientStillPresentsIdentityWhenThePeerRequiresItWithoutAnIssuerHint() {
        val sender = SelfSignedCertificate.generate("sender-with-client-certificate")
        val receiver = SelfSignedCertificate.generate("receiver-requiring-client-certificate")
        val password = CharArray(0)
        val keys = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(receiver.keyStore(password), password) }
        val trust = object : javax.net.ssl.X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<java.security.cert.X509Certificate>()
            override fun checkClientTrusted(
                chain: Array<out java.security.cert.X509Certificate>?,
                authType: String?,
            ) {
                if (chain?.firstOrNull()?.let { LocalSendFingerprint.matches(sender.fingerprint, it) } != true) {
                    throw java.security.cert.CertificateException("unexpected client certificate")
                }
            }
            override fun checkServerTrusted(
                chain: Array<out java.security.cert.X509Certificate>?,
                authType: String?,
            ) {
                throw java.security.cert.CertificateException("server certificate is unexpected on this test endpoint")
            }
        }
        val serverContext = javax.net.ssl.SSLContext.getInstance("TLS")
            .apply { init(keys.keyManagers, arrayOf(trust), null) }
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            (serverContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket).use { server ->
                server.needClientAuth = true
                server.soTimeout = 5_000
                val received = worker.submit<String> {
                    (server.accept() as javax.net.ssl.SSLSocket).use { connection ->
                        connection.soTimeout = 5_000
                        connection.startHandshake()
                        val certificate = connection.session.peerCertificates.single() as java.security.cert.X509Certificate
                        val request = connection.inputStream.bufferedReader(Charsets.UTF_8)
                        while (!request.readLine().isNullOrEmpty()) {
                            // Consume the request headers before returning the test response.
                        }
                        connection.outputStream.write(
                            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"
                                .toByteArray(Charsets.UTF_8)
                        )
                        LocalSendFingerprint.ofCertificate(certificate)
                    }
                }
                LocalSendClient("127.0.0.1", server.localPort, "https", receiver.fingerprint, identity = sender).info()
                assertEquals(sender.fingerprint, received.get(5, java.util.concurrent.TimeUnit.SECONDS))
            }
        } finally {
            worker.shutdownNow()
        }
    }

    private fun newServer(onPeerRegistered: (LocalSendProtocol.Device) -> Unit = {}) = LocalSendServer(
        identity = SelfSignedCertificate.generate("localsend-guard-test"),
        selfProvider = {
            LocalSendProtocol.Device(
                alias = "test",
                version = LocalSendProtocol.PROTOCOL_VERSION,
                deviceModel = "jvm",
                deviceType = "mobile",
                fingerprint = "00",
                port = LocalSendProtocol.DEFAULT_PORT,
                protocol = "https",
                host = "",
                announce = false
            )
        },
        receivedDir = temporary.newFolder(),
        onPeerRegistered = onPeerRegistered,
    )

    private class BrokenPipeInputStream : InputStream() {
        override fun read(): Int = throw IOException("broken pipe")
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            throw IOException("broken pipe")
    }

    private class FakeSocket(
        private val input: InputStream?,
        private val output: OutputStream? = null,
        private val address: InetAddress? = null,
    ) : Socket() {
        override fun getInputStream(): InputStream = input ?: throw IOException("no input")
        override fun getOutputStream(): OutputStream = output ?: throw IOException("no output")
        override fun getInetAddress(): InetAddress? = address
        // An unconnected Socket refuses setSoTimeout in some JDKs; the handler only needs it to be
        // accepted, not enforced.
        override fun setSoTimeout(timeout: Int) = Unit
        override fun close() = Unit
    }
}
