package org.fcitx.fcitx5.android.input

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.*
import org.junit.Test

class PersonalizedLearningPolicyTest {
    private fun allows(type: Int?, options: Int = 0): Boolean =
        PasswordFieldPolicy.allowsLearning(type, options)

    @Test fun passwordsAndMissingEditorsNeverLearn() {
        assertFalse(allows(null))
        assertFalse(allows(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertFalse(allows(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertFalse(allows(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertFalse(allows(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test fun noPersonalizedLearningOverridesOrdinaryEditor() {
        assertFalse(allows(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        assertTrue(allows(InputType.TYPE_CLASS_TEXT))
    }
}
