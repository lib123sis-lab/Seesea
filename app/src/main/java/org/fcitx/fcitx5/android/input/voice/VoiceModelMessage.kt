// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.text.format.Formatter
import org.fcitx.fcitx5.android.R

internal object VoiceModelMessage {
    fun describe(context: Context, state: VoiceModelStatus.State): String = when (state) {
        VoiceModelStatus.State.Ready -> ""
        VoiceModelStatus.State.NotDownloaded -> context.getString(
            R.string.i18n_input_voice_model_not_downloaded
        )
        is VoiceModelStatus.State.MissingFiles -> context.getString(
            R.string.i18n_input_voice_model_missing_files,
            // Two names are enough to act on; the full list used to be truncated mid-file.
            if (state.files.size <= 2) state.files.joinToString(", ")
            else state.files.take(2).joinToString(", ") + " (+${state.files.size - 2})"
        )
        is VoiceModelStatus.State.SizeMismatch -> context.getString(
            R.string.i18n_input_voice_model_file_mismatch,
            state.file,
            Formatter.formatFileSize(context, state.expectedBytes),
            Formatter.formatFileSize(context, state.actualBytes)
        )
        is VoiceModelStatus.State.EngineLoadFailed -> context.getString(
            R.string.i18n_input_voice_engine_load_failed,
            state.reason
        )
    }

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
