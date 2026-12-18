// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import org.fcitx.fcitx5.android.data.learning.AndroidLearningEvidenceStorage
import org.fcitx.fcitx5.android.data.learning.CorrectionLearning

import org.fcitx.fcitx5.android.data.learning.LearningStateContract

/** Wires the input-layer learning model into the data-layer backup contract. */
object CorrectionLearningBootstrap {

    fun install() {
        AndroidLearningEvidenceStorage.pinMirror = { directory, pins ->
            if (NativePinnedStore.available()) NativePinnedStore.sync(directory, pins) else null
        }
        LearningStateContract.install { bytes ->
            CorrectionLearning.fromState(bytes, System.currentTimeMillis(), 0).recordCount()
        }
    }
}
