// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.floating

import org.fcitx.fcitx5.android.input.bar.ComposingCandidatePolicy

/** Keep after-commit predictions from reopening the hardware candidate overlay. */
internal object FloatingCandidateVisibility {
    fun show(clientPreedit: Boolean, panelPreedit: Boolean, hasContent: Boolean): Boolean =
        ComposingCandidatePolicy.show(!clientPreedit && !panelPreedit, hasContent)
}
