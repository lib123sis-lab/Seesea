// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.*
import org.junit.Test

class LocalSendConnectionsTest {
    @Test fun disableClosesActiveTransportAndBlocksLateWorkEvenAfterReenable() {
        val session = LocalSendConnections()
        val local = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, local).use { server ->
            Socket(local, server.localPort).use { sending ->
                server.accept().use { receiving ->
                    receiving.soTimeout = 2000
                    assertTrue(session.attach(sending))
                    session.stop()
                    assertTrue(sending.isClosed)
                    assertEquals(-1, receiving.getInputStream().read())
                }
            }
        }
        session.stop()
        val fresh = LocalSendConnections()
        Socket().use { socket ->
            assertFalse(session.attach(socket))
            assertTrue(socket.isClosed)
        }
        Socket().use { socket ->
            assertTrue(fresh.attach(socket))
            fresh.detach(socket)
            fresh.stop()
            assertFalse(socket.isClosed)
        }
    }
}
