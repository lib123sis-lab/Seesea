/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.view.View
import android.view.inputmethod.BaseInputConnection
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class FinishCommittedHostCompositionTest {
    @Test fun preservesEnglishAndChineseTextAndFinishesSpan() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (word in listOf("hello", "你好")) {
                val connection = BaseInputConnection(View(instrumentation.targetContext), true)
                connection.commitText("prefix ", 1)
                connection.setComposingText(word, 1)
                val editable = requireNotNull(connection.editable)
                assertEquals(7, BaseInputConnection.getComposingSpanStart(editable))

                FinishCommittedHostComposition.finish(connection)

                assertEquals("prefix $word", editable.toString())
                assertEquals(-1, BaseInputConnection.getComposingSpanStart(editable))
                connection.commitText(" ", 1)
                assertEquals("prefix $word ", editable.toString())
            }
        }
    }
}
