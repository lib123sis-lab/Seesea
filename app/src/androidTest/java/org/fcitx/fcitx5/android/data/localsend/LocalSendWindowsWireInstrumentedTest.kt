// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.content.Context
import org.fcitx.fcitx5.android.ui.clipboard.SharedSources
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import java.net.InetAddress
import org.junit.Assert.assertTrue
import android.util.Base64
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.net.Inet4Address
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Explicit opt-in synthetic endpoints, over USB tunnels or one specified Wi-Fi subnet. */
class LocalSendWindowsWireInstrumentedTest {
    private fun sandbox(): Context {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val parent = File(app.cacheDir.canonicalFile, "diagnostics").apply { mkdirs() }
        val root = File.createTempFile("wire-", ".tmp", parent)
        check(root.delete() && root.mkdir())
        return object : ContextWrapper(app) {
            override fun getCacheDir() = root
            override fun getFilesDir() = File(root, "private")
        }
    }

    private fun uri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(InstrumentationRegistry.getInstrumentation().targetContext, "${context.packageName}.clipboard-sync.images", file)

    private fun stage(context: Context, name: String, data: ByteArray): File {
        val source = File(context.cacheDir, name).apply { writeBytes(data) }
        val content = uri(context, source)
        assertEquals("content", content.scheme)
        val copy = requireNotNull(LocalSendOutbox.stage(context, listOf(content)).files.single())
        assertTrue(LocalSendOutbox.isStagedCopy(context, copy))
        assertEquals(name, LocalSendOutbox.displayName(copy))
        assertArrayEquals(data, copy.readBytes())
        check(source.delete())
        return copy
    }

    @Test fun multipleSharePublishesEveryVerifiedFileToDownloads() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 29)
        val ctx = sandbox()
        val token = java.util.UUID.randomUUID().toString().take(8)
        val sources = List(17) { File(ctx.cacheDir, "Seesea-$token-$it.txt").apply { writeText("payload-$it") } }
        val streams = ArrayList(sources.map { uri(ctx, it) })
        val share = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE)
            .putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, streams)
        assertEquals(streams, SharedSources.collect(ctx, share).map { it.uri })
        share.clipData = android.content.ClipData.newRawUri("sample", streams.first()).also { clip ->
            streams.drop(1).take(7).forEach { clip.addItem(android.content.ClipData.Item(it)) }
        }
        val items = SharedSources.collect(ctx, share)
        assertEquals(streams, items.map { it.uri })
        val files = LocalSendOutbox.stage(ctx, items.mapNotNull { it.uri }).files
        val left = SelfSignedCertificate.generate("sender")
        val right = SelfSignedCertificate.generate("receiver")
        val sender = LocalSendProtocol.Device("sender", LocalSendProtocol.PROTOCOL_VERSION, null, "mobile",
            left.fingerprint, ANDROID_PORT, "https", host = "127.0.0.1")
        var peer = sender.copy(alias = "receiver", fingerprint = right.fingerprint, port = 0)
        val completed = java.util.concurrent.CountDownLatch(17)
        val saved = java.util.concurrent.ConcurrentHashMap<String, Uri>()
        val server = LocalSendServer(right, { peer }, File(ctx.cacheDir, "received"),
            confirm = { it.files.size == 17 },
            onStored = { _, _, file -> saved[file.name] = ReceivedDownloads.publish(ctx, file, false); completed.countDown() })
        try {
            peer = peer.copy(port = server.start(0, InetAddress.getByName(peer.host)))
            val result = LocalSendSender.send(peer, sender, files, identity = left)
            assertEquals(result.failure.toString(), 17, result.sent)
            assertTrue(completed.await(30, TimeUnit.SECONDS))
            assertEquals(17, saved.size)
            for (file in sources) {
                val published = saved.getValue(file.name)
                ctx.contentResolver.query(published, arrayOf("relative_path","is_pending"), null, null, null)!!.use {
                    assertTrue(it.moveToFirst())
                    assertEquals("Download/Seesea/", it.getString(0))
                    assertEquals(0, it.getInt(1))
                }
                assertArrayEquals(file.readBytes(), ctx.contentResolver.openInputStream(published)!!.use { it.readBytes() })
            }
            val copy = ReceivedDownloads.publish(ctx, sources.first(), true)
            saved["copy"] = copy
            assertTrue(copy != saved.getValue(sources.first().name))
            assertEquals(copy, ReceivedDownloads.publish(ctx, sources.first(), true))
            assertTrue(sources.first().isFile)
            if (InstrumentationRegistry.getArguments().getString("inspectFolder") == "yes") {
                ReceivedDownloads.open(ctx)
                Thread.sleep(12000)
            }
        } finally {
            server.stop()
            saved.values.forEach { ctx.contentResolver.delete(it, null, null) }
            ctx.cacheDir.deleteRecursively()
        }
    }

    @Test fun historySwitchDoesNotDisableTransfersOrDeleteFiles() {
        val base = sandbox()
        val ctx = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("test-log-" + base.cacheDir.name, mode)
        }
        val peer = LocalSendProtocol.Device("test", "2.1", null, "desktop", "fixture", 1234, "https")
        val file = File(ctx.cacheDir, "fixture.txt").apply { writeText("hello") }
        fun record() = LocalSendTransferLog.recordSend(ctx, peer, listOf(file),
            LocalSendSender.Result(1, 0, false, null))
        try {
            record()
            assertEquals(1, LocalSendTransferLog.recent(ctx).size)
            LocalSendTransferLog.clear(ctx)
            assertTrue(LocalSendTransferLog.recent(ctx).isEmpty())
            LocalSendSettings.saveHistory(ctx, false)
            record()
            assertTrue(LocalSendTransferLog.recent(ctx).isEmpty())
            assertTrue(LocalSendSettings.allowed(ctx))
            assertEquals("hello", file.readText())
            LocalSendSettings.saveHistory(ctx, true)
            record()
            assertEquals(1, LocalSendTransferLog.recent(ctx).size)
        } finally {
            base.deleteSharedPreferences("test-log-" + base.cacheDir.name)
            base.cacheDir.deleteRecursively()
        }
    }

    @Test fun receivedAndOutgoingHistoryOpensOriginalFiles() {
        val base = sandbox()
        val ctx = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("test-log-" + base.cacheDir.name, mode)
        }
        val root = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "received").apply { mkdirs() }
        val doc = File.createTempFile("history-", ".pdf", root).apply { writeText("test") }
        val peer = LocalSendProtocol.Device("desktop", "2.1", null, "desktop", "target", 1234, "https")
        val source = File(ctx.cacheDir, "original.mp3").apply { writeText("sound") }
        val original = uri(ctx, source)
        try {
            LocalSendSettings.saveHistory(ctx, false)
            LocalSendTransferLog.recordReceived(ctx, "ignored", peer.alias, doc)
            assertTrue(LocalSendTransferLog.recent(ctx).isEmpty())
            LocalSendSettings.saveHistory(ctx, true)
            LocalSendTransferLog.recordReceived(ctx, "received", peer.alias, doc)
            LocalSendTransferLog.recordSend(ctx, peer, listOf(source), LocalSendSender.Result(0, 1, false), listOf(original))
            val (failed, received) = LocalSendTransferLog.recent(ctx)
            assertEquals("target", failed.fingerprint)
            assertEquals(LocalSendTransferLog.Status.FAILED, failed.status)
            assertEquals(original, LocalSendTransferLog.fileUri(ctx, failed))
            assertTrue(received.received)
            val view = org.fcitx.fcitx5.android.ui.main.settings.TransferHistoryPreference.viewIntent(ctx, received)
            assertEquals("application/pdf", view?.type)
            assertTrue(LocalSendTransferLog.fileUri(ctx, received.copy(name = "../private")) == null)
            LocalSendTransferLog.clear(ctx)
            assertTrue(doc.isFile && source.isFile)
        } finally {
            doc.delete()
            base.deleteSharedPreferences("test-log-" + base.cacheDir.name)
            base.cacheDir.deleteRecursively()
        }
    }

    @Test fun pinnedWindowsPickerUpload() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("probePort"))
        val context = sandbox()
        try {
            val phone = SelfSignedCertificate.generate("Picker test")
            val self = LocalSendProtocol.Device("Android", LocalSendProtocol.PROTOCOL_VERSION,
                null, "mobile", phone.fingerprint, ANDROID_PORT, "https", host = "127.0.0.1")
            val peer = self.copy(alias = "Windows", deviceType = "desktop",
                fingerprint = requireNotNull(args.getString("probeFingerprint")),
                port = requireNotNull(args.getString("probePort")).toInt())
            val bytes = context.assets.open("theme/scenery/sanxia.webp").use { it.readBytes() }
            val files = if (args.getString("probeBatch") == "1") {
                LocalSendClient(peer.host, peer.port, peer.protocol, peer.fingerprint, phone)
                    .sendText("Seesea pinned\n最近的文字", self)
                (1..5).map { stage(context, "三峡 图片 $it.webp", bytes) }
            } else listOf(stage(context, "三峡 图片.webp", bytes))
            val result = LocalSendSender.send(peer, self, files, identity = phone)
            assertEquals(result.failure?.message, files.size, result.sent)
            assertEquals(0, result.failed)
        } finally {
            context.cacheDir.deleteRecursively()
        }
    }

    @Test fun unreadablePickerItemIsNotReportedAsSuccessOrRetriedWithoutBytes() {
        val context = sandbox()
        try {
            val source = File(context.cacheDir, "same.png").apply { writeText("fixture") }
            val content = uri(context, source)
            val missing = uri(context, File(context.cacheDir, "missing.png"))
            val selection = LocalSendOutbox.stage(context, listOf(content, missing, content))
            assertEquals(listOf(0, 2), selection.positions)
            assertEquals(2, selection.files.distinct().size)
            val success = LocalSendSender.Result(2, 0, false).also {
                it.files = List(2) { LocalSendSender.FileResult("same.png", LocalSendSender.FileStatus.SUCCESS) }
            }
            val result = selection.merge(success)
            assertEquals(1, result.failed)
            assertEquals(2, result.sent)
            val peer = LocalSendProtocol.Device("fixture", LocalSendProtocol.PROTOCOL_VERSION, null,
                "mobile", "a".repeat(64), ANDROID_PORT, "https", host = "127.0.0.1")
            val rows = LocalSendTransferLog.recordSend(context, peer, selection.picks.map { it.file }, result)
            assertEquals(listOf("same.png", "missing.png", "same.png"), rows.map { it.name })
            assertEquals(LocalSendTransferLog.Status.FAILED, rows[1].status)
            assertTrue(LocalSendTransferLog.remove(context, rows[1].id))
            assertTrue(source.exists())
            assertEquals(listOf(rows[0].id, rows[2].id), LocalSendTransferLog.recent(context).map { it.id })
            val allMissing = LocalSendOutbox.stage(context, listOf(missing))
            assertEquals(1, allMissing.merge(LocalSendSender.Result(0, 0, false)).failed)
        } finally {
            context.cacheDir.deleteRecursively()
        }
    }

    @Test fun failedUploadDiscardsStagingAndHistoryCanBeRemoved() {
        val left = SelfSignedCertificate.generate("Synthetic sender")
        val right = SelfSignedCertificate.generate("Synthetic receiver")
        val sender = LocalSendProtocol.Device("left", LocalSendProtocol.PROTOCOL_VERSION, null, "mobile",
            left.fingerprint, ANDROID_PORT, "https", host = "127.0.0.1")
        val context = sandbox()
        val received = File(context.cacheDir, "received")
        var peer = sender.copy(alias = "right", fingerprint = right.fingerprint, port = 0)
        val registered = ArrayBlockingQueue<LocalSendProtocol.Device>(1)
        val server = LocalSendServer(right, { peer }, received, onPeerRegistered = { registered.offer(it) }, confirm = { true })
        try {
            peer = peer.copy(port = server.start(0, InetAddress.getByName(peer.host)))
            val client = LocalSendClient(peer.host, peer.port, peer.protocol, peer.fingerprint, identity = left)
            client.register(sender)
            assertEquals(sender.fingerprint, registered.poll(5, TimeUnit.SECONDS)?.fingerprint)
            val data = Base64.decode(FIXTURE_PNG, Base64.DEFAULT)
            val files = listOf(stage(context, "ok.png", data), stage(context, "retry.bin", data.reversedArray()))
            // The token must be accepted before the receiver can write even a temporary file.
            val item = LocalSendProtocol.FileEntry("x", "denied.png", files.first().length())
            val session = client.prepareUpload(LocalSendProtocol.PrepareUploadRequest(sender, mapOf(item.id to item)))
            val denied = runCatching { client.upload(session.sessionId, item.id, "wrong", files.first()) {} }.exceptionOrNull()
            assertTrue(denied.toString(), denied?.message?.contains("HTTP 403") == true)
            assertTrue(received.listFiles()!!.isEmpty())

            // Corrupt just the second file after hashes are computed. The server uses random
            // staging names, so a directory called retry.bin.part no longer triggers a failure.
            val first = LocalSendSender.send(peer, sender, files, identity = left,
                onAwaitingApproval = { files.last().writeBytes(data) })
            assertEquals(1, first.sent)
            assertEquals(1, first.failed)
            LocalSendTransferLog.recordSend(context, peer, files, first)
            LocalSendOutbox.cleanup(context, files)
            assertTrue(files.none { it.exists() })
            val rows = LocalSendTransferLog.recent(context)
            assertEquals(2, rows.size)
            assertEquals(LocalSendTransferLog.Status.SUCCESS, rows.first().status)
            val failed = rows.single { it.status == LocalSendTransferLog.Status.FAILED }
            assertEquals("retry.bin", failed.name)
            assertTrue(!File(received, failed.name).exists())
            assertTrue(first.files.any { it.reason?.contains("HTTP 400") == true })
            assertTrue(LocalSendTransferLog.remove(context, failed.id))
            assertTrue(!LocalSendTransferLog.remove(context, failed.id))
            assertTrue(LocalSendTransferLog.remove(context, rows.first().id))
            assertTrue(LocalSendTransferLog.recent(context).isEmpty())
            assertArrayEquals(data, File(received, "ok.png").readBytes())
        } finally {
            server.stop()
            check(context.cacheDir.deleteRecursively())
        }
    }

    @Test fun textAndPngTravelBothDirectionsOverPinnedHttps() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("v058_wire_mode") ?: "usb"
        require(mode == "usb" || mode == "lan")
        val fingerprint = args.getString("v058_windows_fixture_fingerprint")
        if (mode == "lan") require(fingerprint?.matches(Regex("[0-9a-fA-F]{64}")) == true)
        else assumeTrue(fingerprint?.matches(Regex("[0-9a-fA-F]{64}")) == true)
        val wire = if (mode == "lan") lanConfig(args, instrumentation.targetContext) else
            WireConfig("127.0.0.1", WINDOWS_PORT, ANDROID_PORT, "")
        val context = sandbox()
        val root = context.cacheDir
        val phone = SelfSignedCertificate.generate("V058 Android fixture")
        val self = LocalSendProtocol.Device(
            alias = "V058 Android fixture",
            version = LocalSendProtocol.PROTOCOL_VERSION,
            deviceModel = "Android fixture",
            deviceType = "mobile",
            fingerprint = phone.fingerprint,
            port = wire.androidPort,
            protocol = "https",
            capabilities = listOf("text"),
        )
        val incomingText = ArrayBlockingQueue<String>(1)
        val incomingFiles = ArrayBlockingQueue<File>(1)
        val server = LocalSendServer(
            confirm = { true },
            identity = phone,
            selfProvider = { self },
            receivedDir = File(root, "received"),
            onFileReceived = { incomingFiles.offer(it) },
            onTextReceived = { text, remote ->
                if (mode != "lan" || remote == wire.windowsHost) incomingText.offer(text)
            },
        )
        try {
            assertEquals(wire.androidPort, server.start(wire.androidPort, if (mode == "usb") InetAddress.getByName("127.0.0.1") else null))
            val bytes = Base64.decode(FIXTURE_PNG, Base64.DEFAULT)
            val suffix = if (mode == "lan") "-${wire.token}" else ""
            val file = stage(context, "android-fixture$suffix.png", bytes)
            var found: LocalSendProtocol.Device? = null
            LocalSendScanner(null) { found = it }.probe(wire.windowsHost, wire.windowsPort)
            val peer = requireNotNull(found) { "TCP discovery failed" }
            assertEquals(wire.windowsHost, peer.host)
            assertEquals(wire.windowsPort, peer.port)
            assertEquals("https", peer.protocol)
            assertEquals(requireNotNull(fingerprint).lowercase(), peer.fingerprint.lowercase())
            val client = LocalSendClient(
                host = wire.windowsHost,
                port = wire.windowsPort,
                protocol = "https",
                fingerprint = requireNotNull(fingerprint),
                identity = phone,
            )
            val info = client.info()
            assertEquals("V058 Windows fixture", info.alias)
            assertEquals(fingerprint.lowercase(), info.fingerprint.lowercase())
            client.register(self)
            client.sendText("V058 Android synthetic text 五|${phone.fingerprint}" + if (mode == "lan") "|${wire.token}" else "")
            fun sha256(data: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
                .digest(data).joinToString("") { "%02x".format(it) }
            val sentHash = sha256(file.readBytes())
            val result = LocalSendSender.send(peer, self, listOf(file), identity = phone)
            assertEquals(result.failure.toString(), 1, result.sent)
            assertEquals(LocalSendSender.FileStatus.SUCCESS, result.files.single().status)
            assertEquals("V058 Windows synthetic text 五" + if (mode == "lan") "|${wire.token}" else "", incomingText.poll(45, TimeUnit.SECONDS))
            val received = requireNotNull(incomingFiles.poll(45, TimeUnit.SECONDS)) { "Windows did not send a fixture image" }
            assertEquals("windows-fixture$suffix.png", received.name)
            val downloaded = requireNotNull(context.contentResolver.openInputStream(uri(context, received))).use { it.readBytes() }
            val image = requireNotNull(BitmapFactory.decodeByteArray(downloaded, 0, downloaded.size))
            assertEquals(1, image.width)
            assertEquals(1, image.height)
            image.recycle()
            android.util.Log.i("SeeseaWire", "content URI staged, TCP discovered, pinned, registered, received PNG opened")
            val receivedHash = sha256(downloaded)
            android.util.Log.i("SeeseaWire", "sent=$sentHash received=$receivedHash")
            assertEquals(sentHash, receivedHash)
            assertArrayEquals(bytes, downloaded)
        } finally {
            server.stop()
            check(root.deleteRecursively() && !root.exists())
        }
    }

    private companion object {
        private data class WireConfig(val windowsHost: String, val windowsPort: Int, val androidPort: Int, val token: String)

        private fun privateV4(value: String): Int? {
            val pieces = value.split('.')
            if (pieces.size != 4 || pieces.any { part ->
                    part.isEmpty() || part.length > 3 || (part.length > 1 && part[0] == '0') ||
                        part.any { it !in '0'..'9' } || (part.toIntOrNull() ?: 256) > 255
                }) return null
            val octets = pieces.map(String::toInt)
            if (!(octets[0] == 10 || (octets[0] == 172 && octets[1] in 16..31) ||
                    (octets[0] == 192 && octets[1] == 168))) return null
            return octets.fold(0) { address, octet -> (address shl 8) or octet }
        }

        private fun lanConfig(args: Bundle, context: android.content.Context): WireConfig {
            require(args.getString("v058_lan_opt_in") == "true")
            val windowsHost = requireNotNull(args.getString("v058_wire_windows_ipv4"))
            val androidHost = requireNotNull(args.getString("v058_wire_android_ipv4"))
            val windows = requireNotNull(privateV4(windowsHost))
            val android = requireNotNull(privateV4(androidHost))
            require(windows != android)
            val windowsPort = args.getString("v058_wire_windows_port")?.toIntOrNull()
            val androidPort = args.getString("v058_wire_android_port")?.toIntOrNull()
            require(windowsPort != null && windowsPort in 49152..65535)
            require(androidPort != null && androidPort in 49152..65535)
            val token = requireNotNull(args.getString("v058_wire_token"))
            require(token.matches(Regex("[0-9a-f]{32}")))
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val network = requireNotNull(connectivity.activeNetwork)
            require(connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
            val links = requireNotNull(connectivity.getLinkProperties(network)).linkAddresses
            require(links.any { link ->
                val address = link.address as? Inet4Address ?: return@any false
                val own = address.address.fold(0) { acc, byte -> (acc shl 8) or (byte.toInt() and 255) }
                val prefix = link.prefixLength
                if (own != android || prefix !in 1..30) return@any false
                val mask = -1 shl (32 - prefix)
                val host = windows and mask.inv()
                (windows and mask) == (android and mask) && host != 0 && host != mask.inv()
            })
            return WireConfig(windowsHost, windowsPort, androidPort, token)
        }

        const val ANDROID_PORT = 45318
        const val WINDOWS_PORT = 45317
        const val FIXTURE_PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGPgCV72HwADeQIFJ+lR+AAAAABJRU5ErkJggg=="
    }
}
