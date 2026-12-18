/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSendPeerPlatformTest {

    private fun device(
        model: String? = null,
        type: String? = null,
        host: String = "",
        alias: String = "",
    ) = LocalSendProtocol.Device(
        alias = alias,
        version = "2.1",
        deviceModel = model,
        deviceType = type,
        fingerprint = "fp",
        port = 53317,
        protocol = "https",
        host = host,
    )

    @Test fun onlyAnIPhoneUsesATextFile() {
        assertTrue(LocalSendPeerPlatform.isIPhone(device(model = "iPhone15,4")))
        assertTrue(LocalSendPeerPlatform.isIPhone(device(alias = "Bob 的 IPHONE")))
        for (model in listOf("MacBookPro", "iPad", "Windows", "Pixel", "unknown")) {
            assertFalse(LocalSendPeerPlatform.isIPhone(device(model = model)))
        }
        assertFalse(LocalSendPeerPlatform.isIPhone(device(type = "desktop", alias = "iPhone backup")))
    }
}
