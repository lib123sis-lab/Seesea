/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import java.util.concurrent.CopyOnWriteArrayList

/** Receives a callback after a voice pack has been installed into its final directory. */
internal fun interface VoiceModelInstallListener {
    fun onVoiceModelInstalled()
}

/**
 * Process-local "a model pack just finished installing" signal.
 *
 * The settings screen and the input method share one process, so the voice panel can refresh its
 * cached model state as soon as a download finishes instead of waiting for the next
 * `onAttached()`/`onResume()`. Listeners are invoked from the installer's thread; the voice panel
 * is responsible for hopping to the main thread.
 */
internal object VoiceModelEvents {

    private val listeners = CopyOnWriteArrayList<VoiceModelInstallListener>()

    fun addListener(listener: VoiceModelInstallListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: VoiceModelInstallListener) {
        listeners.remove(listener)
    }

    fun notifyInstalled() {
        // A listener throwing must never fail the download that just completed.
        for (listener in listeners) {
            runCatching { listener.onVoiceModelInstalled() }
        }
    }
}
