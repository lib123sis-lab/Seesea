package org.fcitx.fcitx5.android.input.candidates

import android.text.InputType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class EnglishHabitPolicyTest {
    @Test fun enabledEnglishNaturalTextAcceptsRules() {
        assertTrue(EnglishHabit.permitted(true, true, InputType.TYPE_CLASS_TEXT))
        assertTrue(EnglishHabit.permitted(true, true, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE))
        assertTrue(EnglishHabit.permitted(true, true, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT))
    }

    @Test fun disabledNonEnglishAndSensitiveEditorsLeaveTextUntouched() {
        assertFalse(EnglishHabit.permitted(false, true, InputType.TYPE_CLASS_TEXT))
        assertFalse(EnglishHabit.permitted(true, false, InputType.TYPE_CLASS_TEXT))
        assertFalse(EnglishHabit.permitted(true, true, null))
        for (variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_FILTER)) {
            assertFalse("variation=$variation", EnglishHabit.permitted(true, true, InputType.TYPE_CLASS_TEXT or variation))
        }
        assertFalse(EnglishHabit.permitted(true, true, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        assertFalse(EnglishHabit.permitted(true, true, InputType.TYPE_CLASS_NUMBER))
    }

    @Test fun disabledOrRestrictedFieldsDoNotReadOrRewriteEditorText() {
        var reads = 0
        val read = { reads++; "" as CharSequence? }
        val caps = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        assertEquals("hello.", EnglishHabit.applyIfPermitted("hello.", caps, true, false, read))
        assertEquals("hello.", EnglishHabit.applyIfPermitted("hello.", caps or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, true, true, read))
        assertEquals("hello.", EnglishHabit.applyIfPermitted("hello.", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, true, true, read))
        assertEquals(0, reads)
        assertEquals("Hello. ", EnglishHabit.applyIfPermitted("hello.", caps, true, true, read))
        assertEquals(1, reads)
    }

    @Test fun unknownOrFailingCursorContextNeverAssumesSentenceStart() {
        val caps = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        assertEquals("hello", EnglishHabit.applyIfPermitted("hello", caps, true, true) { null })
        assertEquals("hello", EnglishHabit.applyIfPermitted("hello", caps, true, true) { error("host unavailable") })
    }
}
