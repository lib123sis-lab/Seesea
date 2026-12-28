// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles

/** Allocate height once per layout pass. All dimensions except [floating]'s saved height are pixels. */
internal class KeyboardDeckSizing(private val dp: (Int) -> Int) {
    class Bands(val viewport: Int, val inset: Int, val toolbar: Int, val strip: Int,
                val extra: Int, val hidden: Boolean) {
        val visibleToolbar get() = if (hidden) 0 else toolbar
    }

    class Heights(val panel: Int, val lift: Int, val handle: Int)

    fun floating(size: KeyboardViewportSizing.Size, bands: Bands, preedit: Int, savedHeightDp: Int): Heights {
        val requested = if (savedHeightDp > 0) dp(savedHeightDp) else maxOf(dp(160), size.keyboardHeightPx)
        val minimum = dp(FloatingLayoutProfiles.MIN_HEIGHT_DP)
        val handle = KeyboardViewportSizing.floatingHandleHeightPx(
            bands.viewport, bands.inset, preedit, bands.visibleToolbar, bands.extra,
            minOf(minimum, requested), dp(48), dp(24)
        )
        val keys = KeyboardViewportSizing.floatingKeysHeightPx(
            bands.viewport, bands.inset, preedit, bands.visibleToolbar, handle, bands.extra,
            if (savedHeightDp > 0) minimum else 1, requested
        )
        return Heights(keys + bands.extra, 0, handle)
    }

    fun docked(size: KeyboardViewportSizing.Size, bands: Bands, configured: Int,
               requestedLift: Int, search: Boolean, voice: Boolean): Heights {
        val viewport = if (bands.viewport > 0) minOf(bands.viewport, configured) else configured
        val requested = size.keyboardHeightPx
        // Reserve the ordinary toolbar even when collapsed, so starting a word cannot move the keys.
        // Dictation replaces that toolbar with its controls. Do not reserve them twice.
        val extra = if (voice) 0 else bands.extra
        val available = (viewport - bands.inset - requested - extra - bands.toolbar -
            bands.strip - dp(48)).coerceAtLeast(0)
        val minimum = if (search) maxOf(dp(20), dp(44) - bands.inset) else dp(20)
        val preferred = if (requestedLift == 0) size.bottomPaddingPx else requestedLift
        val normal = if (size.tiny) size.bottomPaddingPx else minOf(maxOf(minimum, preferred), available)
        val lift = if (voice) KeyboardViewportSizing.voiceLiftPx(
            normal, viewport, bands.inset, bands.extra, minOf(dp(120), requested)
        ) else normal
        val keys = KeyboardViewportSizing.dockedKeysHeightPx(
            if (voice) viewport else bands.viewport, bands.inset + lift, bands.visibleToolbar,
            if (bands.hidden) 0 else bands.strip, bands.extra, requested
        )
        return Heights(keys + bands.extra, lift, dp(48))
    }
}
