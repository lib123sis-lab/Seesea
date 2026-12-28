// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.input.voice.VoiceRecordingDraft.Update
import org.junit.Assert.*
import org.junit.Test

class VoiceRecordingDraftTest {
    private val session = VoiceDictationSession().apply { completed = "previous" }
    private val draft = VoiceRecordingDraft(session, "en")

    @Test fun partialUpdatesShareOneRenderAndLeaveTheCommittedPrefixAlone() {
        assertEquals(Update.SCHEDULE, draft.queue(" one"))
        assertEquals(Update.IGNORED, draft.queue(null))
        assertEquals(Update.REPLACED, draft.queue(" two"))
        assertEquals("previous two", draft.takePreview(true))
        assertNull(draft.takePreview(true))
        assertFalse(draft.hasNewSpeech())
        assertEquals(Update.SCHEDULE, draft.queue(" three"))
        assertNull(draft.takePreview(false))
        assertNull(session.pendingPartial)
        assertEquals("previous", session.completed)
    }

    @Test fun staleRecorderCannotConsumeOrReplaceTheNewDraft() {
        draft.queue(" old")
        session.invalidate()
        val next = VoiceRecordingDraft(session, "en")
        next.queue(" new")
        assertNull(draft.takePreview(true))
        assertEquals(Update.IGNORED, draft.queue(" late"))
        assertFalse(draft.append("late") { error("stale result") })
        session.completed += " segment"
        draft.finish { error("stale finalizer") }
        assertFalse(draft.hasNewSpeech())
        assertEquals("previous segment new", next.takePreview(true))
    }

    @Test fun onlyTheCurrentRecordingIsPunctuated() {
        draft.finish { error("empty turn") }
        session.completed += " next"
        assertTrue(draft.hasNewSpeech())
        draft.finish { it.uppercase() + "!" }
        assertEquals("previous NEXT!", session.completed)
    }
}
