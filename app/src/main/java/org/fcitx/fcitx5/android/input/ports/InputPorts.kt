// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.ports

/**
 * ARC-1: narrow ports the input view depends on. Concrete components stay behind these
 * interfaces so candidate/toolbar/window behaviour can be faked in tests.
 */
fun interface CandidatePort {
    /** Capture the row identity now. Validate the session again when the action runs. */
    fun selectionAction(index: Int, text: String): () -> Unit
}

fun interface ToolbarPort {
    fun setVisible(visible: Boolean)
}

interface WindowPort<in W> {
    fun onWindowAttached(window: W)
    fun onWindowDetached(window: W)
}