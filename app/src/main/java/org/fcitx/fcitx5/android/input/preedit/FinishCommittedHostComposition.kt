/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.view.inputmethod.InputConnection
import timber.log.Timber

/** Finish a verified host composition without replacing its already-committed text. */
internal object FinishCommittedHostComposition {
    fun finish(connection: InputConnection) {
        try {
            connection.finishComposingText()
        } catch (failure: Throwable) {
            Timber.w(failure, "commit: finishComposingText failed")
        }
    }
}
