// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.floating

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingCandidateVisibilityTest {
    @Test fun predictionsAloneDoNotKeepOverlayVisibleAfterCommit() {
        assertFalse(FloatingCandidateVisibility.show(false, false, true))
    }

    @Test fun eitherPreeditSourceCanShowRealCandidates() {
        assertTrue(FloatingCandidateVisibility.show(true, false, true))
        assertTrue(FloatingCandidateVisibility.show(false, true, true))
        assertTrue(FloatingCandidateVisibility.show(true, true, true))
    }

    @Test fun composingWithNoVisibleContentDoesNotCreateEmptyOverlay() {
        assertFalse(FloatingCandidateVisibility.show(true, false, false))
        assertFalse(FloatingCandidateVisibility.show(false, true, false))
    }
}
