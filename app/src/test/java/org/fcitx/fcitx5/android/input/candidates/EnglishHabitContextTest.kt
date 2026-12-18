package org.fcitx.fcitx5.android.input.candidates

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnglishHabitContextTest {
    private val token = Any()
    private val caps = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

    private fun state(start: Int = 0, text: String? = "hello") = EnglishHabitContext.Snapshot(
        token, 1, 3, 4, text != null, start + (text?.length ?: 0), start + (text?.length ?: 0),
        start, start + (text?.length ?: 0), text
    )

    private fun apply(word: String, before: String, snapshot: EnglishHabitContext.Snapshot): String =
        EnglishHabit.applyIfPermitted(word, caps, true, true) {
            EnglishHabitContext.read({ snapshot }) { _, count -> before.takeLast(count) }
        }

    @Test fun sentenceContextExcludesVerifiedComposingText() {
        assertEquals("Hello", apply("hello", "hello", state()))
        assertEquals("Hello", apply("hello", "Done. hello", state(6)))
        assertEquals("world", apply("world", "hello world", state(6, "world")))
        assertEquals("hello", apply("hello", "hello hello", state(6)))
        assertEquals("Hello", apply("Hello", "hello", state()))
    }

    @Test fun unverifiedCompositionDoesNotGuessSentenceStart() {
        assertEquals("hello", apply("hello", "ello", state()))
        assertEquals("hello", apply("hello", "other", state()))
        assertEquals("hello", apply("hello", "hello", state().copy(selectionStart = 3, selectionEnd = 3)))
        assertEquals("hello", apply("hello", "hello", state().copy(selectionStart = 1, selectionEnd = 5)))
        assertNull(EnglishHabitContext.read({ state() }) { _, _ -> null })
        assertNull(EnglishHabitContext.read({ state().copy(preeditActive = false) }) { _, _ -> "hello" })
        assertNull(EnglishHabitContext.read({ state().copy(compositionStart = 4) }) { _, _ -> "hello" })
    }

    @Test fun changedEditorOrEpochDiscardsContext() {
        for (change in listOf<(EnglishHabitContext.Snapshot) -> EnglishHabitContext.Snapshot>(
            { it.copy(connection = Any()) }, { it.copy(session = 2) },
            { it.copy(editGeneration = 4) }, { it.copy(preeditGeneration = 5) },
            { it.copy(composition = "other") }, { it.copy(selectionStart = 4) }
        )) {
            var calls = 0
            assertNull(EnglishHabitContext.read({ if (++calls == 1) state() else change(state()) }) { _, _ -> "hello" })
        }
    }

    @Test fun existingGateAvoidsAllReadsForSensitiveOrDisabledEditors() {
        var reads = 0
        val excluded = listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        for (variation in excluded) {
            assertEquals("hello", EnglishHabit.applyIfPermitted("hello", InputType.TYPE_CLASS_TEXT or variation, true, true) {
                reads++; ""
            })
        }
        assertEquals("hello", EnglishHabit.applyIfPermitted("hello", caps or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, true, true) {
            reads++; ""
        })
        assertEquals("hello", EnglishHabit.applyIfPermitted("hello", caps, true, false) { reads++; "" })
        assertEquals(0, reads)
        assertEquals("Done. ", EnglishHabitContext.read({ state(text = null) }) { _, _ -> "Done. " })
    }

    @Test fun boundedUnitContextSupportsPreviewAndVerifiesHostComposingText() {
        val preview = state(start = 3, text = null).copy(preeditActive = true)
        assertNull(EnglishHabitContext.read({ preview }) { _, _ -> "100" })
        assertEquals("100", EnglishHabitContext.readBounded({ preview }, { _, count ->
            assertEquals(3, count)
            "100"
        }, 17, allowPreviewOnly = true))
        assertNull(EnglishHabitContext.readBounded({ preview }, { _, _ -> "00" }, 17, allowPreviewOnly = true))
        assertEquals("100", EnglishHabitContext.readBounded({ state(3, "km") }, { _, _ -> "100km" },
            17, allowPreviewOnly = true))
        assertNull(EnglishHabitContext.readBounded({ state(3, "km") }, { _, _ -> "100cm" },
            17, allowPreviewOnly = true))
    }
}
