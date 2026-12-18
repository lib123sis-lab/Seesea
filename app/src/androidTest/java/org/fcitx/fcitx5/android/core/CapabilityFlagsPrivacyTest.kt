package org.fcitx.fcitx5.android.core

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.*
import org.junit.Test

class CapabilityFlagsPrivacyTest {
    @Test fun numericPasswordHasNativePasswordCapability() {
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD }
        val flags = CapabilityFlags.fromEditorInfo(info)
        assertTrue(flags.has(CapabilityFlag.Number))
        assertTrue(flags.has(CapabilityFlag.Password))
    }
    @Test fun ordinaryNumberIsNotPassword() {
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER }
        assertFalse(CapabilityFlags.fromEditorInfo(info).has(CapabilityFlag.Password))
    }
    @Test fun noPersonalizedLearningReachesNativeSensitiveBit() {
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        assertTrue(CapabilityFlags.fromEditorInfo(info).has(CapabilityFlag.Sensitive))
    }
    @Test fun actualAndroidEditorMetadataDrivesLearningAndNativePrivacyFlags() {
        val ordinary = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        assertTrue(org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(ordinary))
        assertFalse(CapabilityFlags.fromEditorInfo(ordinary).has(CapabilityFlag.PasswordOrSensitive))

        val optedOut = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        assertFalse(org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(optedOut))
        assertTrue(CapabilityFlags.fromEditorInfo(optedOut).has(CapabilityFlag.Sensitive))

        for (variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or variation }
            assertFalse(org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(info))
            assertTrue(CapabilityFlags.fromEditorInfo(info).has(CapabilityFlag.Password))
        }
        val numeric = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD }
        assertFalse(org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(numeric))
        assertTrue(CapabilityFlags.fromEditorInfo(numeric).has(CapabilityFlag.Password))
        assertFalse(org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(null))
    }
}
