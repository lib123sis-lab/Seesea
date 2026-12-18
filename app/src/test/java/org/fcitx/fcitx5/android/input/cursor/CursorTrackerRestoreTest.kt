// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.cursor

import org.junit.Assert.*
import org.junit.Test

class CursorTrackerRestoreTest {
    @Test fun rejectedRestoreKeepsPriorSelectionPrediction() {
        val tracker = CursorTracker()
        tracker.resetTo(5)
        tracker.predict(2, 5)
        assertFalse(tracker.predictIfAccepted(5, 5) { false })
        assertTrue(tracker.latest.rangeEquals(2, 5))
    }

    @Test fun acceptedReverseRangeIsPredictedBeforeEditorCallback() {
        val tracker = CursorTracker()
        tracker.resetTo(5)
        assertTrue(tracker.predictIfAccepted(5, 2) {
            assertTrue(tracker.latest.rangeEquals(5, 2))
            true
        })
        assertTrue(tracker.latest.rangeEquals(5, 2))
    }

    @Test fun editorExceptionIsRejectedAndRemovesOnlyItsOwnPrediction() {
        val tracker = CursorTracker()
        tracker.resetTo(5)
        tracker.predict(2, 5)
        assertFalse(tracker.predictIfAccepted(5, 5) { throw IllegalStateException("editor failed") })
        assertTrue(tracker.latest.rangeEquals(2, 5))
    }

    @Test fun fatalErrorsAreNotSwallowedAndStillRemovePrediction() {
        val tracker = CursorTracker()
        tracker.resetTo(5)
        assertThrows(AssertionError::class.java) {
            tracker.predictIfAccepted(2, 5) { throw AssertionError("fatal") }
        }
        assertTrue(tracker.latest.rangeEquals(5, 5))
    }
}
