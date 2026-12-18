/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * Legacy entry point kept for call sites that only need the JNI load result.
 *
 * New code should use [VoiceEngineReport], which also reports the ONNX Runtime library and the
 * sherpa classes jar version instead of returning a single opaque string.
 */
internal object VoiceJniProbe {

    @Synchronized
    fun probe(): String = VoiceEngineReport.snapshot().jniResult
}
