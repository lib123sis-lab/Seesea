package org.fcitx.fcitx5.android.core

import org.junit.Assert.*
import org.junit.Test

class CandidateReadGuardTest {
    @Test fun lateClientPreeditDoesNotInvalidateTheSameEventAndPanel() {
        assertEquals(0, CandidateReadGuard.readMask(0, true, true, "ni", "ni", "ni", 16, 16))
    }
    @Test fun changedPanelOrEventCannotRead() {
        assertNotEquals(0, CandidateReadGuard.readMask(0, true, true, "ni", "ni", "hao", 16, 16))
        assertNotEquals(0, CandidateReadGuard.readMask(0, true, false, "ni", "ni", "ni", 16, 16))
    }
    @Test fun clientMustStillMatchWhenSelecting() {
        assertTrue(CandidateReadGuard.clientMatches("ni", "ni"))
        assertFalse(CandidateReadGuard.clientMatches("ni", "hao"))
    }
    @Test fun rejectsEmptyCompositionAndUnsafeRange() {
        assertNotEquals(0, CandidateReadGuard.readMask(0, true, true, "", "", "", 16, 16))
        assertNotEquals(0, CandidateReadGuard.readMask(0, true, true, "ni", "ni", "ni", 16, 17))
    }
}
