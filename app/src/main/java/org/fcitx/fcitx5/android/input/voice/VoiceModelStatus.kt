/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.voice.VoicePackModels

import java.io.File

/**
 * File-level compatibility check for the on-demand voice packs.
 *
 * "The model is not compatible with this device" used to be printed for every [LinkageError]
 * raised while building a recognizer. That sentence hides the difference between a pack that was
 * never fully downloaded (the user can fix it from settings) and a native engine that cannot load
 * at all (the device cannot run it). [State] describes what is actually on disk: which file is
 * missing, or which byte count disagrees with the catalogue.
 *
 * Directories are passed in so the checks stay pure JVM code and can be unit tested without an
 * Android context.
 */
internal object VoiceModelStatus {

    sealed interface State {
        data object Ready : State

        /** Nothing has been downloaded yet: the panel should offer the download button. */
        data object NotDownloaded : State

        data class MissingFiles(val files: List<String>) : State

        data class SizeMismatch(
            val file: String,
            val expectedBytes: Long,
            val actualBytes: Long,
        ) : State

        /**
         * The files are on disk but the native runtime cannot be used. Downloading again cannot
         * help; [reason] names the missing symbol/library or the version mismatch.
         */
        data class EngineLoadFailed(val reason: String) : State
    }

    /** Streaming zipformer model for [language] (`filesDir/voice/<lang>-sherpa`). */
    fun streaming(directory: File, language: String): State =
        inspect(directory, SherpaVoiceModels.files(language).map { it.local to it.bytes })

    /** Neural punctuation pack (`filesDir/voice-models/punct`). */
    fun punctuation(directory: File): State =
        inspect(directory, VoicePackModels.PUNCT_PACK.files.map { it.local to it.bytes })

    /**
     * Engine-level status. Files can be complete while the native library is unusable; in that
     * case the UI must say why instead of sending the user to download again.
     */
    fun engine(report: VoiceEngineReport.Snapshot): State =
        if (report.ok) State.Ready else State.EngineLoadFailed(report.reason())

    private fun inspect(directory: File, expected: List<Pair<String, Long>>): State {
        val missing = expected
            .filter { (name, _) -> !File(directory, name).isFile }
            .map { it.first }
        // "Nothing downloaded yet" is the normal first-run state, not a broken pack. Reporting it
        // as a long list of missing files made the panel show a truncated, alarming message.
        if (missing.size == expected.size) return State.NotDownloaded
        if (missing.isNotEmpty()) return State.MissingFiles(missing)
        for ((name, bytes) in expected) {
            val actual = File(directory, name).length()
            if (actual != bytes) return State.SizeMismatch(name, bytes, actual)
        }
        return State.Ready
    }
}
