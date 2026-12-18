/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.localsend

/**
 * Validation for the device alias announced to LocalSend peers.
 *
 * The alias travels in the discovery announce packet, so it has to survive JSON
 * encoding and stay short enough for peer lists on the other side.
 */
object DeviceNameRules {
    /** Product limit for the label shown in the settings header and sent to peers. */
    const val MAX_NAME_CHARS = 32

    fun name(value: String): String {
        require(value.toByteArray(Charsets.UTF_8).size in 1..128 && value.none { Character.isISOControl(it) })
        return value
    }
}
