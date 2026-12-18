// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

import org.junit.Test;
import static org.junit.Assert.*;

public class CandidateImageRestorePolicyTest {
    @Test public void rotationKeepsOnlyTheCurrentGeneration() {
        assertTrue(CandidateImageRestorePolicy.canRestore("choice", "choice", true, true));
        assertFalse(CandidateImageRestorePolicy.canRestore("choice", "choice", true, false));
    }
    @Test public void processRecreationCanReissueOnlyThePersistedCurrentChoice() {
        assertTrue(CandidateImageRestorePolicy.canRestore("choice", "choice", false, false));
        assertFalse(CandidateImageRestorePolicy.canRestore("old-choice", "reset-or-new-choice", false, false));
        assertFalse(CandidateImageRestorePolicy.canRestore("choice", null, false, false));
        assertFalse(CandidateImageRestorePolicy.canRestore(null, null, false, false));
    }
}
