// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import timber.log.Timber

/**
 * TCP fallback discovery.
 *
 * Multicast and broadcast are unreliable on phone hotspots (the AP may not forward them) and
 * Windows may drop inbound UDP, but a plain TCP connect to port 53317 works in both directions.
 * So every few seconds we walk our own /24 and ask every host for `/info`.
 *
 * The peer is authenticated by the SHA-256 of the certificate it presents, exactly like the
 * normal LocalSend flow, so a scanned peer cannot impersonate another device afterwards.
 */
internal class LocalSendScanner(
    private val traceDir: java.io.File?,
    private val onPeer: (LocalSendProtocol.Device) -> Unit
) {
    @Volatile
    private var running = false
    private var thread: Thread? = null
    private val connections = LocalSendConnections()

    fun start() {
        if (running) return
        running = true
        thread = Thread({
            // Uncaught throwables on a worker thread kill the process; keep the scanner silent
            // and stoppable instead.
            runCatching { loop() }
                .onFailure {
                    running = false
                    Timber.tag(TAG).w(it, "localsend scan loop stopped")
                }
        }, "localsend-scan").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        connections.stop()
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        while (running) {
            runCatching { scanOnce() }
            if (!running) return
            try {
                Thread.sleep(SCAN_INTERVAL_MS)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun trace(message: String) {
        val dir = traceDir ?: return
        runCatching {
            dir.mkdirs()
            java.io.File(dir, "localsend-scan.log").appendText(message + "\n")
        }
    }

    private fun scanOnce() {
        val hosts = candidates()
        trace("scan ${hosts.size} hosts")
        if (hosts.isEmpty()) return
        val pool = Executors.newFixedThreadPool(minOf(16, hosts.size))
        try {
            for (host in hosts) {
                if (!running) break
                pool.execute { if (running) probe(host) }
            }
        } finally {
            pool.shutdown()
            try {
                pool.awaitTermination(4, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }
        }
    }

    private fun candidates(): List<String> {
        val out = LinkedHashSet<String>()
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { nic ->
            if (!runCatching { nic.isUp }.getOrDefault(false)) return@forEach
            if (runCatching { nic.isLoopback }.getOrDefault(false)) return@forEach
            nic.interfaceAddresses.forEach { address ->
                val inet = address.address as? Inet4Address ?: return@forEach
                if (inet.isLoopbackAddress) return@forEach
                val prefix = address.networkPrefixLength.toInt().coerceIn(8, 30)
                val local = toInt(inet.address)
                val mask = if (prefix == 0) 0 else -1 shl (32 - prefix)
                var first = (local and mask) + 1
                var last = (local or mask.inv()) - 1
                // Keep the probe bounded on large corporate subnets.
                if (last - first > 255) {
                    first = local and 0xFFFFFF00.toInt()
                    last = first + 254
                }
                for (value in first..last) {
                    if (value == local) continue
                    out += ip(value)
                }
            }
        }
        return out.toList()
    }

    private fun toInt(bytes: ByteArray): Int =
        ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)

    private fun ip(value: Int): String =
        "${(value ushr 24) and 0xFF}.${(value ushr 16) and 0xFF}.${(value ushr 8) and 0xFF}.${value and 0xFF}"

    internal fun probe(host: String, port: Int = LocalSendProtocol.DEFAULT_PORT) {
        val plain = Socket()
        if (!connections.attach(plain)) return
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            plain.soTimeout = READ_TIMEOUT_MS
            trace("connect ok $host")
            val ssl = tlsFactory.socketFactory.createSocket(
                plain, host, port, true
            ) as SSLSocket
            ssl.startHandshake()
            val cert = ssl.session.peerCertificates.firstOrNull() as? X509Certificate ?: return
            ssl.outputStream.write(
                ("GET ${LocalSendProtocol.API_PREFIX}/info HTTP/1.1\r\n" +
                    "Host: $host\r\nConnection: close\r\n\r\n").toByteArray()
            )
            ssl.outputStream.flush()
            val text = ssl.inputStream.readBytes().toString(Charsets.UTF_8)
            val body = text.substringAfter("\r\n\r\n", "")
            val device = LocalSendProtocol.Device.parse(body, host)
            trace("info $host -> ${device?.alias ?: "unparsable"}")
            if (device == null) return
            onPeer(device.copy(fingerprint = LocalSendFingerprint.ofCertificate(cert)))
        } catch (_: Exception) {
            // Nothing is listening there; that is the normal case for most hosts.
        } catch (error: Throwable) {
            // Native TLS errors and OOM can surface as Errors; the pool thread must not die.
            trace("probe failed $host: ${error::class.simpleName}: ${error.message}")
        } finally {
            connections.detach(plain)
            runCatching { plain.close() }
        }
    }

    private companion object {
        const val TAG = "LocalSendScanner"
        const val SCAN_INTERVAL_MS = 20_000L
        const val CONNECT_TIMEOUT_MS = 150
        const val READ_TIMEOUT_MS = 1500

        val trustAll: X509TrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val tlsFactory: SSLContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }
    }
}
