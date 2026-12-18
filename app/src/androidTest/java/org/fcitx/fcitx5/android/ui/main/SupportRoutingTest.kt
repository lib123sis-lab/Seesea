// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class SupportRoutingTest {
    @Test fun rejectOtherHostsAndCrossChannelLinks() {
        val ali = SupportChannel.ALIPAY
        val wx = SupportChannel.WECHAT
        for (bad in listOf("https://qr.alipay.com.evil.invalid/a", "https://qr.alipay.com@evil.invalid/a",
            "http://qr.alipay.com/a", "https://qr.alipay.com/", "wxp://", "intent://pay", "file:///sdcard/a")) {
            assertNull(ali.intentFor(bad))
            assertNull(wx.intentFor(bad))
        }
        assertNull(wx.intentFor("https://qr.alipay.com/example"))
        assertNull(ali.intentFor("wxp://example"))
    }

    @Test fun routesOnlyToSelectedWalletWithoutPaymentParameters() {
        for ((channel, raw) in listOf(SupportChannel.ALIPAY to "https://qr.alipay.com/example",
            SupportChannel.WECHAT to "wxp://example")) {
            val intent = requireNotNull(channel.intentFor(raw))
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(channel.app, intent.`package`)
            assertEquals(raw, intent.dataString)
            assertNull(intent.extras)
        }
    }
}
