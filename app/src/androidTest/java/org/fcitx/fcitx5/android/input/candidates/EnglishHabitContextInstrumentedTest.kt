package org.fcitx.fcitx5.android.input.candidates

import android.text.InputType
import android.text.Selection
import android.view.View
import android.view.inputmethod.BaseInputConnection
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class EnglishHabitContextInstrumentedTest {
    @Test fun composingWordIsReplacedWithSentenceCapitalWithoutLossOrDuplication() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val connection = BaseInputConnection(View(instrumentation.targetContext), true)
            connection.commitText("Done. ", 1)
            connection.setComposingText("hello", 1)
            val editable = requireNotNull(connection.editable)
            val start = BaseInputConnection.getComposingSpanStart(editable)
            val end = BaseInputConnection.getComposingSpanEnd(editable)
            val caret = Selection.getSelectionStart(editable)
            val snapshot = EnglishHabitContext.Snapshot(connection, 1, 1, 1, true,
                caret, caret, start, end, "hello")
            val result = EnglishHabit.applyIfPermitted("hello",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, true, true) {
                EnglishHabitContext.read({ snapshot }) { _, count -> connection.getTextBeforeCursor(count, 0) }
            }
            assertEquals("Hello", result)
            connection.commitText(result, 1)
            assertEquals("Done. Hello", editable.toString())
            assertEquals(-1, BaseInputConnection.getComposingSpanStart(editable))
        }
    }
}
