// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import timber.log.Timber

/**
 * UDP multicast discovery for LocalSend peers, as described by the LocalSend protocol:
 * announcements are JSON [LocalSendProtocol.Device] payloads sent to 224.0.0.167:53317.
 */
class LocalSendDiscovery(
    private val self: () -> LocalSendProtocol.Device,
    private val onPeer: (LocalSendProtocol.Device) -> Unit,
    /** 已知对端地址：组播被路由器/系统过滤时，用单播把公告直接送给它们。 */
    private val knownHosts: () -> List<String> = { emptyList() },
) {
    private val running = AtomicBoolean(false)
    private val renewMemberships = AtomicBoolean(false)
    private val seen = ConcurrentHashMap<String, Announcement>()
    @Volatile private var socket: MulticastSocket? = null
    private val memberships = mutableMapOf<Int, NetworkInterface>()
    private var receiver: Thread? = null
    @Volatile private var announcer: Thread? = null
    @Volatile internal var receiverOnly = false

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val group = InetAddress.getByName(LocalSendProtocol.MULTICAST_ADDRESS)
            val multicast = MulticastSocket(null)
            socket = multicast
            multicast.apply {
                reuseAddress = true
                bind(InetSocketAddress(LocalSendProtocol.DEFAULT_PORT))
                timeToLive = 1
                // Sending to a broadcast address throws unless SO_BROADCAST is enabled; the hotspot
                // fallback below depends on it.
                broadcast = true
            }
            refreshMembership(group, multicast, multicastInterfaces())
            // A thread body with no handler above it kills the process on any uncaught throwable.
            receiver = thread(name = "localsend-discovery", isDaemon = true) {
                runCatching { receiveLoop(multicast, group) }
                    .onFailure { Timber.tag(TAG).w(it, "localsend discovery loop stopped") }
            }
            announcer = thread(name = "localsend-announce", isDaemon = true) {
                runCatching { announceLoop(multicast) }
                    .onFailure { Timber.tag(TAG).w(it, "localsend announce loop stopped") }
            }
        } catch (error: Throwable) {
            // No multicast support (or port taken): discovery is optional, the HTTPS server and
            // TCP scanner still work. Reset so a later start() can retry.
            stop()
            Timber.tag(TAG).w(error, "localsend discovery start failed")
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        socket?.close()
        socket = null
        synchronized(memberships) { memberships.clear() }
        receiver?.interrupt()
        receiver = null
        announcer?.interrupt()
        announcer = null
    }

    /** Interrupt the existing sleep; no socket work on a connectivity callback thread. */
    internal fun networkChanged() {
        seen.clear()
        renewMemberships.set(true)
        announcer?.interrupt()
    }

    /** Sends one discovery announcement immediately (also sent periodically while running). */
    fun announce() {
        val multicast = socket ?: return
        val payload = self().registerJson().toByteArray(Charsets.UTF_8)
        val group = runCatching { InetAddress.getByName(LocalSendProtocol.MULTICAST_ADDRESS) }.getOrNull() ?: return
        // Phones with an active hotspot expose the LAN through a bridge interface; sending only on the
        // default route would pick the cellular uplink. Announce on every multicast capable interface.
        val anyBroadcast = runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()
        val interfaces = multicastInterfaces()
        refreshMembership(group, multicast, interfaces)
        interfaces.forEach { nic ->
            runCatching {
                multicast.networkInterface = nic
                runCatching {
                    multicast.send(DatagramPacket(payload, payload.size, group, LocalSendProtocol.DEFAULT_PORT))
                }.onFailure { trace("multicast $nic: ${it.message}") }
                // Hotspot bridges often drop multicast; a subnet broadcast still reaches the peer.
                val targets = buildList {
                    nic.interfaceAddresses.mapNotNullTo(this) { it.broadcast }
                    if (anyBroadcast != null) add(anyBroadcast)
                }.distinct()
                targets.forEach { address ->
                    runCatching {
                        multicast.send(DatagramPacket(payload, payload.size, address, LocalSendProtocol.DEFAULT_PORT))
                    }.onFailure { trace("broadcast $address: ${it.message}") }
                }
            }.onFailure { trace("announce failed: ${it.message}") }
        }
        // 部分 Wi-Fi（AP 隔离/IGMP snooping、iOS 本地网络权限缺失）会把组播吞掉，
        // 但单播 UDP 仍能到达：对已经看到过的对端直接补一发 announcements。
        knownHosts().distinct().filter { it.isNotBlank() }.forEach { host ->
            runCatching {
                val address = InetAddress.getByName(host)
                multicast.send(DatagramPacket(payload, payload.size, address, LocalSendProtocol.DEFAULT_PORT))
            }.onFailure { trace("unicast $host: ${it.message}") }
        }
    }

    private fun trace(message: String) = Timber.tag(TAG).d(message)

    private fun multicastInterfaces(): List<NetworkInterface> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
    }.getOrDefault(emptyList())

    /** Wi-Fi and hotspot interfaces can appear after startup. Keep the HTTPS endpoint alive. */
    private fun refreshMembership(group: InetAddress, multicast: MulticastSocket, interfaces: List<NetworkInterface>) {
        val address = InetSocketAddress(group, LocalSendProtocol.DEFAULT_PORT)
        synchronized(memberships) {
            if (socket !== multicast || !running.get()) return
            // A hotspot can reappear with an identical interface index and address.
            val stale = if (renewMemberships.getAndSet(false)) memberships.values.toList()
                else memberships.values.filterNot { old -> interfaces.any { it.index == old.index && it == old } }
            if (stale.isNotEmpty()) seen.clear()
            else {
                val cutoff = TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) - DEDUPE_INTERVAL_MS
                for ((key, last) in seen) if (last.receivedAt <= cutoff) seen.remove(key, last)
            }
            for (old in stale) {
                runCatching { multicast.leaveGroup(address, old) }
                memberships.remove(old.index)
            }
            for (nic in interfaces) {
                if (nic.index in memberships) continue
                runCatching { multicast.joinGroup(address, nic) }.onSuccess { memberships[nic.index] = nic }
            }
        }
    }

    private fun announceLoop(owner: MulticastSocket) {
        while (running.get() && socket === owner) {
            runCatching { announce() }.onFailure { Timber.tag(TAG).d(it, "announcement failed") }
            if (!running.get() || socket !== owner) break
            // Keep listening and stay inside the 45 s peer expiry window even if one packet is lost.
            runCatching { Thread.sleep(if (receiverOnly) 15_000L else ANNOUNCE_INTERVAL_MS) }
        }
    }

    private fun receiveLoop(multicast: MulticastSocket, group: InetAddress) {
        val buffer = ByteArray(MAX_PACKET)
        while (running.get()) {
            val packet = DatagramPacket(buffer, buffer.size)
            val ok = runCatching { multicast.receive(packet) }.isSuccess
            if (!ok) {
                if (multicast.isClosed || !running.get()) break
                // Transient interface loss must not spin the receiver at full CPU.
                runCatching { Thread.sleep(250L) }
                continue
            }
            val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
            val host = packet.address?.hostAddress ?: continue
            val device = LocalSendProtocol.Device.parse(text, host) ?: continue
            acceptAnnouncement(device, TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
        }
        runCatching { multicast.leaveGroup(group) }
    }

    internal fun acceptAnnouncement(device: LocalSendProtocol.Device, now: Long) {
        if (device.fingerprint.equals(self().fingerprint, ignoreCase = true)) return
        val key = device.fingerprint.lowercase()
        val previous = seen[key]
        if (previous != null && previous.matchesEndpoint(device) &&
            now - previous.receivedAt < DEDUPE_INTERVAL_MS
        ) return
        seen[key] = Announcement(device, now)
        runCatching { onPeer(device) }
    }

    private data class Announcement(val device: LocalSendProtocol.Device, val receivedAt: Long) {
        fun matchesEndpoint(next: LocalSendProtocol.Device) =
            device.host == next.host && device.port == next.port && device.protocol == next.protocol &&
                device.alias == next.alias && device.capabilities == next.capabilities
    }

    private companion object {
        const val TAG = "LocalSendDiscovery"
        const val MAX_PACKET = 4096
        const val ANNOUNCE_INTERVAL_MS = 5000L
        const val DEDUPE_INTERVAL_MS = 2000L
    }
}
