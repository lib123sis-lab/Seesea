/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.ninekey

/**
 * Which events are allowed to drop the local digit run.
 *
 * Opening the expanded candidate window detaches the keyboard view and collapsing it attaches a
 * new one; both are window changes, not a new editor. Treating them as a session boundary wiped
 * the pinyin the user had already typed (field report: expand then collapse emptied the
 * composition).
 */
internal object NineKeySessionRetention {

    // A decoder cache hit alone says nothing about the strip after a window reset.
    fun canReuseStrip(digits: String, published: String?, hasWords: Boolean, prediction: Boolean) =
        digits.isNotEmpty() && digits == published && hasWords && !prediction

    enum class Event {
        NewSession,
        Commit,
        EngineSelection,
        WindowAttach,
        WindowDetach,
    }

    /**
     * @param keepAcrossWindowSwitch true while an expand/collapse toggle is moving the keyboard
     *   between windows; the detach/attach pair it causes must keep the run.
     */
    fun clearsSession(event: Event, keepAcrossWindowSwitch: Boolean = false): Boolean =
        when (event) {
            Event.NewSession, Event.Commit, Event.EngineSelection -> true
            Event.WindowAttach, Event.WindowDetach -> !keepAcrossWindowSwitch
        }
}
