/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.broadcast

import org.fcitx.fcitx5.android.core.FormattedText
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must

/** Only event values from the current editor may participate in a transition. */
internal class PreeditPresence {
    private var hasClient = false
    private var hasPanel = false
    val empty get() = !hasClient && !hasPanel

    fun update(client: Boolean?, panel: Boolean?): Boolean {
        val previous = empty
        if (client != null) hasClient = client
        if (panel != null) hasPanel = panel
        return previous != empty
    }
}

class PreeditEmptyStateComponent :
    UniqueComponent<PreeditEmptyStateComponent>(), Dependent, InputBroadcastReceiver, ManagedHandler by managedHandler() {

    private val presence = PreeditPresence()
    private val broadcaster: InputBroadcaster by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()

    val isEmpty: Boolean get() = presence.empty

    override fun onStartInput(info: android.view.inputmethod.EditorInfo, capFlags: org.fcitx.fcitx5.android.core.CapabilityFlags) {
        // Drop stale composing state when focus changes or an editor restarts.
        // The normal input-view receivers each reset their own bar state.
        presence.update(false, false)
    }

    fun updatePreeditEmptyState(
        clientPreedit: FormattedText? = null,
        preedit: FormattedText? = null
    ) {
        if (!presence.update(clientPreedit?.isNotEmpty(), preedit?.isNotEmpty())) return
        broadcaster.onPreeditEmptyStateUpdate(isEmpty)
        returnKeyDrawable.updateDrawableOnPreedit(isEmpty)
    }

}
