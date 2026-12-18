/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.broadcast

import org.fcitx.fcitx5.android.input.ports.WindowPort
import android.view.inputmethod.EditorInfo
import androidx.annotation.DrawableRes
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent.CandidateListEvent
import org.fcitx.fcitx5.android.core.FcitxEvent.InputPanelEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.mechdancer.dependency.DynamicScope

interface InputBroadcastReceiver : WindowPort<InputWindow> {

    /**
     * Monotonic sequence of the broadcast about to be delivered. Receivers can use it to detect
     * that they missed updates and re-read cached engine state; the default keeps old receivers
     * source-compatible.
     */
    fun onEventSequence(sequence: Long) {}

    fun onScopeSetupFinished(scope: DynamicScope) {}

    fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {}

    fun onClientPreeditUpdate(data: FormattedText) {}

    fun onInputPanelUpdate(data: InputPanelEvent.Data) {}

    fun onImeUpdate(ime: InputMethodEntry) {}

    fun onCandidateUpdate(data: CandidateListEvent.Data) {}

    fun onStatusAreaUpdate(actions: Array<Action>) {}

    fun onSelectionUpdate(start: Int, end: Int) {}

    override fun onWindowAttached(window: InputWindow) {}

    override fun onWindowDetached(window: InputWindow) {}

    fun onPunctuationUpdate(mapping: Map<String, String>) {}

    fun onPreeditEmptyStateUpdate(empty: Boolean) {}

    fun onReturnKeyDrawableUpdate(@DrawableRes resourceId: Int) {}

}