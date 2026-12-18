/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * Decides what the voice panel's record button should do, without touching Android or native code.
 *
 * The 2026-12 "voice crashes on open" report had two shapes of bad input: a double tap that asked
 * for a second recorder while the first one was still starting, and a tap arriving while the model
 * was being prepared or the insertion guard was busy. Both used to fall through into [VoiceWindow]
 * paths that create native objects; the policy makes every such combination an explicit no-op
 * instead of letting each call site re-implement the checks (and forget one).
 */
internal object VoiceStartPolicy {

    enum class Action {
        /** Start a new recording. */
        RECORD,

        /** Stop the running recording. */
        STOP,

        /** Ask [VoiceWindow] to prepare the acoustic model, then auto-start. */
        PREPARE_MODEL,

        /** Show the permission hint and open the microphone permission activity. */
        REQUEST_PERMISSION,

        /** Do nothing: starting now would duplicate or corrupt the current session. */
        IGNORE,
    }

    /**
     * @param active the panel is attached and owns the current input session
     * @param recording a recorder is already running
     * @param loading the model is being prepared
     * @param permissionGranted `RECORD_AUDIO` is granted
     * @param modelReady a recognizer instance exists for the current language
     * @param insertionBusy a transcript insertion is in flight
     */
    fun action(
        active: Boolean,
        recording: Boolean,
        loading: Boolean,
        permissionGranted: Boolean,
        modelReady: Boolean,
        insertionBusy: Boolean,
    ): Action = when {
        !active -> Action.IGNORE
        insertionBusy -> Action.IGNORE
        // Recording wins over every other flag: the same tap must stop, never start a second
        // recorder or wait for a model that is not needed while audio is being captured.
        recording -> Action.STOP
        loading -> Action.IGNORE
        !permissionGranted -> Action.REQUEST_PERMISSION
        !modelReady -> Action.PREPARE_MODEL
        else -> Action.RECORD
    }
}
