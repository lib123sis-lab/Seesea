/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.text.TextUtils
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class VoiceDictationWindowInstrumentedTest {
    @Test fun narrowStatusRemainsOneLineAndPreservesAnnouncement() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val line = VoiceStatusLine.create(instrumentation.targetContext)
            val message = "正在离线识别语音，请稍候".repeat(5)
            line.text = message
            line.measure(View.MeasureSpec.makeMeasureSpec(140, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST))
            line.layout(0, 0, line.measuredWidth, line.measuredHeight)
            assertEquals(1, line.lineCount)
            assertEquals(TextUtils.TruncateAt.END, line.ellipsize)
            assertTrue(requireNotNull(line.layout).getEllipsisCount(0) > 0)
            assertEquals(message, line.text.toString())
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, line.accessibilityLiveRegion)
        }
    }

    @Test fun editorPreservesExistingTextOnCancelThenAcceptsNextResult() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val field = EditText(instrumentation.targetContext)
            field.setText("原文")
            field.setSelection(field.length())
            val connection = object : BaseInputConnection(field, true) {
                override fun getEditable() = field.editableText
            }
            val session = VoiceDictationSession()
            val stale = session.generation
            session.completed = "临时"
            session.pendingPartial = "片段"
            session.discard()
            fun send(token: Long, text: String) = session.commit(token, true, false, text) {
                assertTrue(connection.commitText(it, 1))
            }
            assertFalse(send(stale, "过期"))
            assertEquals("原文", field.text.toString())
            assertTrue(send(session.generation, "你好"))
            assertEquals("原文你好", field.text.toString())
        }
    }
}
