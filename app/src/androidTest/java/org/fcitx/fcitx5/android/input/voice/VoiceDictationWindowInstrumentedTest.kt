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
    @Test fun reversiblePreviewAndExactlyOneCommit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = instrumentation.targetContext
            val previewed = mutableListOf<String>()
            val committed = mutableListOf<String>()
            val panel = DictationChoices(ctx, "原始口述", "整理结果", { previewed.add(it) }) { committed.add(it) }
            panel.colors(0xff000000.toInt(), 0xff122245.toInt(), -1, -1)
            val bar = panel.getChildAt(1) as LinearLayout
            val body = (panel.getChildAt(0) as ScrollView).getChildAt(0) as TextView
            assertEquals(2, bar.childCount)
            assertEquals("整理结果", body.text.toString())
            assertTrue(bar.getChildAt(1).isSelected)
            for (index in listOf(0,1,0)) bar.getChildAt(index).performClick()
            assertEquals(listOf("原始口述", "整理结果", "原始口述"), previewed)
            assertTrue(committed.isEmpty())
            repeat(2) { body.performClick() }
            assertEquals(listOf("原始口述"), committed)
            panel.dismiss()
            bar.getChildAt(1).performClick()
            assertEquals(3, previewed.size)
        }
    }

    @Test fun staleSelectionAfterDismissDoesNotCommit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val panel = DictationChoices(instrumentation.targetContext, "原句", "整理", { fail() }) { fail() }
            panel.dismiss()
            (panel.getChildAt(1) as LinearLayout).getChildAt(0).performClick()
            (panel.getChildAt(0) as ScrollView).getChildAt(0).performClick()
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
