/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * G77/G80: [NineKeyLocalCandidates.preview] is the single authority the strip reads.
 *
 * The directory is published first and the preedit second (one notify), and every clear path in
 * the service only calls `setPreedit(null)`, so clearing the composition must also drop the
 * directory — otherwise the strip would keep showing the syllables of the committed word.
 */
class NineKeyLocalPreviewTest {

    @Test
    fun acceptedDirectoryIsThePreviewUntilCleared() {
        try {
            NineKeyLocalCandidates.setSegmentationPreview("zhe shi zhen kuai le")
            NineKeyLocalCandidates.setPreedit("zhe shi zhen kuai le")
            assertEquals("zhe shi zhen kuai le", NineKeyLocalCandidates.preview())
            assertEquals("zhe shi zhen kuai le", NineKeyLocalCandidates.segmentationPreview())

            // The commit/clear paths only call setPreedit(null).
            NineKeyLocalCandidates.setPreedit(null)
            assertNull(NineKeyLocalCandidates.preview())
            assertNull(NineKeyLocalCandidates.segmentationPreview())
        } finally {
            NineKeyLocalCandidates.clear()
        }
    }

    @Test
    fun compactFallbackIsUsedWhenNoDirectoryWasAccepted() {
        try {
            NineKeyLocalCandidates.setSegmentationPreview(null)
            NineKeyLocalCandidates.setPreedit("zszkl")
            assertEquals("zszkl", NineKeyLocalCandidates.preview())
        } finally {
            NineKeyLocalCandidates.clear()
        }
    }

    @Test
    fun rejectedShorthandDirectoryIsNotReadableBack() {
        try {
            // What the keyboard publishes for a mixed run: preview is the compact fallback, and
            // the shorthand split is deliberately not stored, so it cannot bypass the gate.
            NineKeyLocalCandidates.setSegmentationPreview(null)
            NineKeyLocalCandidates.setPreedit("zszkl")
            assertNull(NineKeyLocalCandidates.segmentationPreview())
        } finally {
            NineKeyLocalCandidates.clear()
        }
    }
}
