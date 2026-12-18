/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.broadcast

import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must

class PreeditEmptyStateComponent :
    UniqueComponent<PreeditEmptyStateComponent>(), Dependent, InputBroadcastReceiver, ManagedHandler by managedHandler() {

    private val fcitx by manager.fcitx()
    private val broadcaster: InputBroadcaster by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()

    var isEmpty: Boolean = true
        private set

    override fun onStartInput(info: android.view.inputmethod.EditorInfo, capFlags: org.fcitx.fcitx5.android.core.CapabilityFlags) {
        // Drop stale composing state when focus changes or an editor restarts.
        // The normal input-view receivers each reset their own bar state.
        isEmpty = true
    }

    fun updatePreeditEmptyState(
        clientPreedit: FormattedText = fcitx.runImmediately { clientPreeditCached },
        preedit: FormattedText = fcitx.runImmediately { inputPanelCached.preedit }
    ) {
        val empty = clientPreedit.isEmpty() && preedit.isEmpty()
        if (isEmpty == empty) return
        isEmpty = empty
        broadcaster.onPreeditEmptyStateUpdate(isEmpty)
        returnKeyDrawable.updateDrawableOnPreedit(isEmpty)
    }

}
