/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceDictationSessionTest {
    @Test fun updatesOnlyTailWithoutSplittingSurrogatePair() {
        assertEquals(3, VoiceDictationSession.stablePrefix("已完成输入", "已完成听写"))
        assertEquals(1, VoiceDictationSession.stablePrefix("好😀", "好😁"))
        assertEquals(0, VoiceDictationSession.stablePrefix("旧", "新"))
    }

    @Test fun commitOnceEvenWhenEditorCallsBackImmediately() {
        assertTrue(session.commit(token, true, false, "你好") {
            assertFalse(session.commit(token, true, false, "你好") { fail() })
        })
        assertFalse(session.commit(token, true, false, "你好") { fail() })
    }

    @Test fun editorChangeDuringCommitDoesNotEraseNextDraft() {
        assertTrue(session.commit(token, true, false, "旧") {
            session.discard()
            session.completed = "新"
        })
        assertEquals("新", session.completed)
    }

    private val session = VoiceDictationSession()
    private var current = true
    private val commits = mutableListOf<String>()
    private val terminal = mutableListOf<String>()
    private val token = session.generation
    private val callbacks = session.listen({ current }, object : VoiceRecognitionListener {
        override fun onPartialResult(hypothesis: String?) { session.pendingPartial = hypothesis }
        override fun onResult(hypothesis: String?) {
            session.completed = VoiceTextFormatter.appendFinal("cn", session.completed, hypothesis.orEmpty())
        }
        override fun onFinalResult(hypothesis: String?) {
            terminal += "final"
            if (!current) return
            onResult(hypothesis)
            if (session.hasNewSpeech(0)) session.commit(token, current, false, session.completed) { commits += it }
        }
        override fun onTimeout() { terminal += "timeout" }
        override fun onError(exception: Exception?) { terminal += "error" }
    })

    @Test fun cancelOrDetachDropsBothKindsOfDraftAndAllLateCallbacks() {
        callbacks.onResult("第一段")
        callbacks.onPartialResult("临时")
        assertNotNull(session.pendingPartial)
        assertTrue(session.completed.isNotBlank())
        session.discard()
        callbacks.onPartialResult("过期")
        callbacks.onResult("旧片段")
        callbacks.onFinalResult("旧结果")
        callbacks.onError(null)
        callbacks.onTimeout()
        assertTrue(commits.isEmpty())
        assertTrue(terminal.isEmpty())
        assertNull(session.pendingPartial)
        assertEquals("", session.completed)
    }

    @Test fun terminalAcceptedOnceAndNeverCommitsPartial() {
        callbacks.onPartialResult("错字")
        callbacks.onResult("你好")
        assertTrue(commits.isEmpty())
        callbacks.onFinalResult("世界")
        callbacks.onFinalResult("重复")
        callbacks.onPartialResult("迟到")
        callbacks.onError(null)
        assertEquals(listOf("你好世界"), commits)
        assertEquals(listOf("final"), terminal)
        assertNull(session.pendingPartial)
        assertEquals("", session.completed)
    }

    @Test fun replacingEditorStillAllowsTerminalCleanupWithoutDelivery() {
        current = false
        callbacks.onPartialResult("旧")
        callbacks.onResult("旧")
        callbacks.onFinalResult("旧")
        assertEquals(listOf("final"), terminal)
        assertEquals("", session.completed)
        assertNull(session.pendingPartial)
        assertTrue(commits.isEmpty())
    }

    @Test fun queuedCommitRechecksSessionEditorAndCapture() {
        fun attempt(recording: Boolean) = session.commit(token, current, recording, "旧") { commits += it }
        assertFalse(attempt(true))
        current = false
        assertFalse(attempt(false))
        current = true
        session.discard()
        session.completed = "新"
        assertFalse(attempt(false))
        assertEquals("新", session.completed)
        assertTrue(commits.isEmpty())
    }

    @Test fun timeoutClosesListenerBeforeLateFinal() {
        callbacks.onTimeout()
        callbacks.onFinalResult("迟到")
        assertEquals(listOf("timeout"), terminal)
        assertTrue(commits.isEmpty())
    }

    @Test fun silentRetryDoesNotConfirmOldDraftOrPartial() {
        session.completed = "旧草稿"
        val start = session.completed.length
        callbacks.onPartialResult("尚未确认")
        assertFalse(session.hasNewSpeech(start))
        callbacks.onResult("你好")
        assertTrue(session.hasNewSpeech(start))
    }
}
