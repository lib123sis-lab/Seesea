/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.text.TextUtils
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class VoiceDictationWindowInstrumentedTest {
    @Test fun warningRemainsSelectableAndOnlyTheHeadingRetries() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = instrumentation.targetContext
            val committed = mutableListOf<String>()
            val panel = DictationChoices(ctx, "先给袁老师。", "先给梁老师。") { committed.add(it) }
            var retries = 0
            panel.retry = { retries++; panel.pending() }
            panel.pending()
            val rows = (panel.getChildAt(0) as ScrollView).getChildAt(0) as LinearLayout
            val heading = rows.getChildAt(4) as TextView
            val button = (panel.getChildAt(1) as LinearLayout).getChildAt(2) as TextView
            panel.flagMeaningChange()
            panel.finish("先给亮老师。")
            assertTrue(button.text.contains('⚠'))
            assertNotNull(button.contentDescription)
            heading.performClick()
            heading.performClick()
            button.performClick()
            assertEquals(1, retries)
            assertTrue(committed.isEmpty())
            assertNull(button.contentDescription)
            panel.flagMeaningChange(allowRetry = false)
            panel.finish("先给梁先生。")
            heading.performClick()
            button.performClick()
            button.performClick()
            assertEquals(1, retries)
            assertEquals(listOf("先给梁先生。"), committed)
        }
    }

    @Test fun interruptedComparisonAndRepeatedTapsOnlyCommitOneCompleteCurrentChoice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = instrumentation.targetContext
            val session = VoiceDictationSession()
            val field = EditText(ctx)
            field.setText("前文")
            field.setSelection(field.length())
            val connection = field.onCreateInputConnection(android.view.inputmethod.EditorInfo())!!
            var callbacks = 0
            var retries = 0
            fun panel(): DictationChoices {
                val ticket = session.generation
                return DictationChoices(ctx, "原始口述", "改写口述") { selected ->
                    callbacks++
                    assertTrue(session.commit(ticket, true, false, selected) {
                        assertTrue(connection.commitText(it, 1))
                    })
                }.apply {
                    retry = {
                        retries++
                        pending()
                    }
                    pending()
                }
            }
            fun DictationChoices.tap(slot: Int) =
                (getChildAt(1) as LinearLayout).getChildAt(slot).performClick()

            val old = panel()
            old.preview("翻译中")
            old.tap(2) // Programmatic and accessibility clicks must also honor disabled state.
            old.finish(null)
            old.tap(2)
            old.tap(2)
            assertEquals(1, retries)
            old.dismiss()
            session.discard()
            val live = panel()
            old.finish("过期回译")
            old.tap(0)
            old.tap(2)
            assertEquals(0, callbacks)
            assertEquals("前文", field.text.toString())
            live.preview("半句")
            live.tap(1)
            live.finish("完整回译")
            live.tap(1)
            live.tap(2)
            live.tap(0)
            assertEquals(1, callbacks)
            assertEquals("前文改写口述", field.text.toString())
            session.discard()
            val next = panel()
            next.finish("新的完整回译")
            next.tap(2)
            next.tap(0)
            assertEquals(2, callbacks)
            assertEquals("前文改写口述新的完整回译", field.text.toString())
        }
    }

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
