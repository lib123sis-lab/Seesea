// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class LiveEditorOutputTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Field {
        val editor = EditText(InstrumentationRegistry.getInstrumentation().targetContext).apply {
            setText("前文后文")
            setSelection(2)
        }
        val host = editor.onCreateInputConnection(EditorInfo())!!
        var active = true
        val output = LiveEditorOutput(host, 2, 2, "") { active }
        fun notifySpan() = output.selection(editor.selectionStart, editor.selectionEnd,
            BaseInputConnection.getComposingSpanStart(editor.text),
            BaseInputConnection.getComposingSpanEnd(editor.text))
        fun expect(text: String) = assertEquals("前文" + text + "后文", editor.text.toString())
    }

    @Test fun speechRevisionsAndFinalPunctuation() = instrumentation.runOnMainSync {
        with(Field()) {
            assertTrue(output.preview("明"))
            assertTrue(output.preview("明田"))
            assertTrue(output.preview("明天"))
            expect("明")
            assertTrue(notifySpan())
            expect("明天")
            assertTrue(notifySpan())
            assertTrue(output.preview("明晚"))
            assertTrue(output.finish("明晚。"))
            assertFalse(output.finish("明晚。"))
            expect("明晚。")
            assertEquals(-1, BaseInputConnection.getComposingSpanStart(editor.text))
        }
    }

    @Test fun translationClearRetranslateAndCancel() = instrumentation.runOnMainSync {
        with(Field()) {
            for (value in listOf("Hello", "Hello World", "", "Good morning")) {
                assertTrue(output.preview(value))
                expect(value)
                assertTrue(notifySpan())
            }
            assertTrue(output.rollback())
            expect("")
        }
    }

    @Test fun cursorChangeOrStaleSessionCannotOverwrite() = instrumentation.runOnMainSync {
        with(Field()) {
            assertTrue(output.preview("甲"))
            assertTrue(notifySpan())
            editor.setSelection(0)
            assertFalse(output.preview("乙"))
            assertFalse(output.rollback())
            expect("甲")
        }
        with(Field()) {
            assertTrue(output.preview("abc"))
            assertTrue(notifySpan())
            active = false
            assertFalse(output.finish("def"))
            expect("abc")
        }
    }

    @Test fun unacknowledgedSpanNeverDuplicates() = instrumentation.runOnMainSync {
        with(Field()) {
            assertTrue(output.preview("Hello"))
            host.finishComposingText()
            assertFalse(notifySpan())
            assertFalse(output.finish("Hello World"))
            expect("Hello")
        }
    }

    @Test fun selectedSourceCanBeRestored() = instrumentation.runOnMainSync {
        with(Field()) {
            editor.setSelection(0, 2)
            val selected = LiveEditorOutput(host, 0, 2, "前文") { true }
            assertTrue(selected.preview("A"))
            assertTrue(selected.selection(1, 1, 0, 1))
            assertTrue(selected.rollback())
            expect("")
        }
    }
}
