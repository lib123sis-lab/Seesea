/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.localsend

/** Only iPhones use a file for clipboard text. No retry as a file after a refused request. */
internal object LocalSendPeerPlatform {
    fun isIPhone(device: LocalSendProtocol.Device): Boolean {
        val model = device.deviceModel.orEmpty()
        if (model.contains("iphone", ignoreCase = true)) return true
        if (device.deviceType.equals("desktop", true) || device.deviceType.equals("tablet", true)) return false
        return listOf(device.deviceType, device.alias, device.host).any {
            it?.contains("iphone", ignoreCase = true) == true
        }
    }

    fun clipboardFileName(stamp: String): String = "clipboard-$stamp.txt"
}
