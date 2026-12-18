// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.learning.CorrectionLearning
import org.fcitx.fcitx5.android.input.learning.LearningEvidenceStatus
import org.junit.Assert.*
import org.junit.Test

class LearningEvidenceStatusTest {
    @Test fun anOldObserverCannotReplaceTheCurrentDiagnosticState() {
        val old = LearningEvidenceStatus.attach()
        val current = LearningEvidenceStatus.attach()
        LearningEvidenceStatus.publish(current, CorrectionLearning(), LearningEvidenceStatus.Persistence.LOCAL, false, true)
        LearningEvidenceStatus.publish(old, CorrectionLearning(), LearningEvidenceStatus.Persistence.MEMORY_ONLY, true, false)
        assertEquals(LearningEvidenceStatus.Persistence.LOCAL, LearningEvidenceStatus.snapshot().persistence)
        assertTrue(LearningEvidenceStatus.snapshot().observing)
        assertFalse(LearningEvidenceStatus.snapshot().pendingWrite)
    }
}
