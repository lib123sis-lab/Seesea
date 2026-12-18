// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalSendDiscoveryTest {
    private val phone = LocalSendProtocol.Device(
        alias = "Phone",
        version = LocalSendProtocol.PROTOCOL_VERSION,
        deviceModel = null,
        deviceType = "mobile",
        fingerprint = "fixture-phone",
        port = LocalSendProtocol.DEFAULT_PORT,
        protocol = "https",
        host = "192.0.2.10",
    )
    private val peers = mutableListOf<LocalSendProtocol.Device>()
    private val discovery = LocalSendDiscovery(
        self = { phone.copy(fingerprint = "fixture-self") },
        onPeer = { peers.add(it) },
    )

    @Test fun endpointChangesTakeEffectInsideTheDuplicateWindow() {
        val newPort = phone.copy(port = 45318)
        val newAddress = newPort.copy(host = "192.0.2.11")
        discovery.acceptAnnouncement(phone, 10_000L)
        discovery.acceptAnnouncement(phone, 10_010L)
        discovery.acceptAnnouncement(newPort, 10_020L)
        discovery.acceptAnnouncement(newPort, 10_030L)
        discovery.acceptAnnouncement(newAddress, 10_040L)

        assertEquals(listOf(phone, newPort, newAddress), peers)
    }

    @Test fun renamingOrRejoiningSameNetworkIsNotSuppressed() {
        val renamed = phone.copy(alias = "平板")
        discovery.acceptAnnouncement(phone, 0L)
        discovery.acceptAnnouncement(renamed, 1L)
        discovery.networkChanged()
        discovery.acceptAnnouncement(renamed, 2L)
        assertEquals(listOf(phone, renamed, renamed), peers)
    }

    @Test fun duplicateBurstsDoNotPostponeDeliveredPresence() {
        discovery.acceptAnnouncement(phone, 0L)
        discovery.acceptAnnouncement(phone, 1_000L)
        discovery.acceptAnnouncement(phone, 1_900L)
        discovery.acceptAnnouncement(phone, 2_000L)

        assertEquals(listOf(phone, phone), peers)
    }
}
