// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.File
import java.io.IOException
import java.security.MessageDigest

fun main(args: Array<String>) {
    val root = File(args[0])
    val identity = SelfSignedCertificate.generate("android-host")
    val peer = LocalSendProtocol.Device("test", "2.1", "Windows", "desktop", args[2],
        args[1].toInt(), "https", host = "127.0.0.1")
    var self = peer.copy(alias = "android", fingerprint = identity.fingerprint, deviceType = "mobile")
    val back = File(root, "android-received")
    val texts = java.util.concurrent.LinkedBlockingQueue<String>()
    val completed = java.util.concurrent.LinkedBlockingQueue<List<File>>()
    var localPort = 0
    val server = LocalSendServer(identity, { self.copy(port = localPort) }, back,
        confirm = { it.host == "127.0.0.1" },
        onTextReceived = { text, _ -> texts.add(text) },
        onFilesReceived = { _, items -> completed.add(items) })
    try {
        localPort = server.start(0, java.net.InetAddress.getByName("127.0.0.1"))
        self = self.copy(port = localPort)
        val client = LocalSendClient(peer.host, peer.port, peer.protocol, peer.fingerprint, identity)
        val timeout = runCatching { client.sendText("synthetic-timeout", self) }.exceptionOrNull()
        check(timeout is LocalSendClient.ApprovalFailure && timeout.status == 408)
        client.sendText("fixture-测试", self)
        val block = ByteArray(65536).also { java.util.Random(7).nextBytes(it) }
        fun create(name: String, blocks: Int) = File(root, name).apply {
            outputStream().use { output -> repeat(blocks) { output.write(block) } }
        }
        val files = listOf(create("big.bin", 1025), create("empty.bin", 0), create("中文 文件.jpg", 2))
        val entry = LocalSendProtocol.FileEntry("f", "cancel.bin", files.last().length(), "application/octet-stream")
        val prepared = client.prepareUpload(LocalSendProtocol.PrepareUploadRequest(self, mapOf("f" to entry)))
        client.cancelUpload(prepared.sessionId)
        check(runCatching {
            client.upload(prepared.sessionId, "f", prepared.fileTokens.getValue("f"), files.last()) {}
        }.isFailure)
        val batch = LocalSendSender.send(peer, self, files, identity = identity)
        check(batch.sent == files.size) { batch.toString() }
        val dropped = create("dropped.bin", 32)
        val next = create("tail.bin", 2)
        val failure = LocalSendSender.send(peer, self, listOf(dropped, next), identity = identity,
            onProgress = { index, _, _ -> if (index == 0) throw IOException("synthetic interruption") })
        check(failure.sent == 1 && failure.failed == 1)
        fun received() = File(root, "received").walk().filter { it.isFile }.toList()
        repeat(100) { if (received().any { it.extension == "part" }) Thread.sleep(20) }
        check(received().none { it.name == dropped.name || it.extension == "part" })
        check(LocalSendSender.send(peer, self, listOf(dropped), identity = identity).sent == 1)
        val expected = files + dropped + next
        val actual = received()
        check(actual.size == expected.size)
        fun hash(file: File): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { stream ->
                while (true) {
                    val n = stream.read(block)
                    if (n < 0) break
                    digest.update(block, 0, n)
                }
            }
            return digest.digest()
        }
        expected.forEach { source ->
            check(hash(source).contentEquals(hash(actual.single { it.name == source.name })))
        }
        val ready = File(root, "android-ready")
        val staged = File(root, "android-ready.tmp")
        staged.writeText("$localPort " + identity.fingerprint)
        check(staged.renameTo(ready))
        check(texts.poll(15, java.util.concurrent.TimeUnit.SECONDS) == "return-测试\n第二行")
        val returned = completed.poll(30, java.util.concurrent.TimeUnit.SECONDS)
        check(returned != null && returned.size == files.size)
        files.forEach { source ->
            check(hash(source).contentEquals(hash(returned.single { it.name == source.name })))
        }
        check(back.listFiles()!!.size == files.size && texts.isEmpty())
        println("PASS: Windows -> Android JVM TLS, multiline text and batch SHA-256")
    } finally {
        server.stop()
    }
    println("PASS: Android JVM -> Windows TLS, hidden browser, text callback, batch, empty file, 64 MiB+, interrupt/reapprove and SHA-256")
}
