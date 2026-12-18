/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context

/**
 * Silero VAD endpointing is always on: "说完约一秒自动停止" is product behaviour, not a
 * preference, so there is deliberately no user-facing switch.
 *
 * The object stays as an internal seam: recorders and engines call [enabled] and the call
 * sites remain testable if we ever need a debug override.
 */
internal object VoiceVadSettings {

    @Suppress("UNUSED_PARAMETER")
    fun enabled(context: Context): Boolean = true
}
