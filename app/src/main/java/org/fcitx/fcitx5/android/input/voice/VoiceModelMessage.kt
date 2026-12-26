// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

internal object VoiceModelMessage {
    /** Names the failing class (and cause) so "not compatible" stops being a dead end. */
    fun linkageErrorDetail(error: LinkageError): String {
        val cause = error.cause
        val detail = (cause ?: error).message?.trim()?.take(140)
        return buildString {
            append(error.javaClass.simpleName)
            if (cause != null && cause.javaClass != error.javaClass) {
                append(" / ").append(cause.javaClass.simpleName)
            }
            if (!detail.isNullOrEmpty()) append(": ").append(detail)
        }
    }
}
