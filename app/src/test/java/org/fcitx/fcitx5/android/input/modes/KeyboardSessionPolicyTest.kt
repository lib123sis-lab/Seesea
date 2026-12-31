// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeSnapshot
import org.fcitx.fcitx5.android.input.keyboard.KeyboardLayouts
import org.junit.Assert.*
import org.junit.Test

class KeyboardSessionPolicyTest {
    private val all = KeyboardMode.entries.map { it.id }
    private fun state(mode: KeyboardMode, english: Boolean = false) =
        KeyboardModeSnapshot(all, listOf(mode.id) + if (english) listOf("english") else emptyList(), all, mode.id, emptyMap())

    @Test fun disabledEnglishCannotReturnViaAnEmptySystemSubtypeOrThePreviousApplication() {
        for (mode in KeyboardMode.entries - KeyboardMode.English) {
            val snapshot = state(mode).copy(selectedId = "english")
            for (options in listOf(0, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, EditorInfo.IME_ACTION_SEARCH)) {
                val policy = KeyboardSessionPolicy.from(snapshot, false, options)
                assertFalse(policy.englishEnabled)
                assertFalse(policy.asciiOnly)
                assertFalse(policy.acceptsSubtype("keyboard-us"))
                assertEquals(mode, policy.selected)
                assertEquals(when {
                    mode.direct -> "keyboard-us"
                    mode.profile != null -> "shuangpin"
                    else -> "pinyin"
                }, policy.engine)
                assertEquals(mode.direct, policy.acceptsUsEngine)
                assertNotEquals("english", InputModeCycle.shortNext("english", snapshot.enabledIds))
            }
        }
    }

    @Test fun asciiOverrideIsTemporaryAndDoesNotEnableOrPersistEnglish() {
        for (mode in KeyboardMode.entries - KeyboardMode.English) {
            val snapshot = state(mode)
            for (password in listOf(false, true)) {
                val options = if (password) 0 else EditorInfo.IME_FLAG_FORCE_ASCII
                val policy = KeyboardSessionPolicy.from(snapshot, password, options)
                assertEquals("keyboard-us", policy.engine)
                assertTrue(policy.acceptsUsEngine)
                assertFalse(policy.acceptsSubtype("pinyin"))
                assertFalse(policy.acceptsSubtype("keyboard-us"))
                assertEquals(KeyboardMode.Pinyin26, KeyboardLayouts.textMode(
                    policy.asciiOnly, false, "keyboard-us", mode, mode, policy.englishEnabled))
                assertEquals(mode, KeyboardSessionPolicy.from(snapshot, false, 0).selected)
                assertEquals(listOf(mode.id), snapshot.enabledIds)
            }
        }
    }

    @Test fun sharingAnEngineDoesNotRequireEnablingTheEnglishLayout() {
        for (mode in KeyboardMode.entries.filter { it.direct }) {
            val policy = KeyboardSessionPolicy.from(state(mode), false, 0)
            assertTrue(policy.acceptsUsEngine)
            assertTrue(policy.ownsUsLayout(mode.id, false))
            assertFalse(policy.ownsUsLayout("english", false))
            assertFalse(policy.ownsUsLayout("english", true))
            assertEquals(mode, KeyboardLayouts.textMode(false, false, policy.engine, mode, null, policy.englishEnabled))
            assertFalse(policy.acceptsSubtype(policy.engine))
        }
    }

    @Test fun queuedSelectionsExpireWhenAnEditorStopsRequiringAsciiOrEnglishIsRemoved() {
        val enabled = state(KeyboardMode.Pinyin26, true).copy(selectedId = "english")
        val removed = enabled.copy(enabledIds = listOf("pinyin_26"))
        val before = KeyboardSessionPolicy.from(enabled, false, 0)
        val password = KeyboardSessionPolicy.from(removed, true, 0)
        val after = KeyboardSessionPolicy.from(removed, false, 0)
        assertTrue(before.ownsUsLayout("english", false))
        assertFalse(password.ownsUsLayout("english", false))
        assertTrue(password.ownsUsLayout("english", true))
        assertFalse(after.ownsUsLayout("english", true))
        assertFalse(after.ownsUsLayout("english", false))
        assertEquals("pinyin", after.engine)
    }

    @Test fun forcedAsciiWithoutEnglishBypassesNativeCompositionOnly() {
        val force = EditorInfo.IME_FLAG_FORCE_ASCII
        val options = force or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        val base = CapabilityFlags(CapabilityFlag.Preedit, CapabilityFlag.Alpha, CapabilityFlag.Sensitive)
        val original = base.flags
        for (mode in KeyboardMode.entries - KeyboardMode.English) {
            val session = KeyboardSessionPolicy.from(state(mode), false, options)
            assertEquals(original or CapabilityFlag.Password.flag, session.engineFlags(base, options).flags)
            assertEquals(original, base.flags)
            val enabled = KeyboardSessionPolicy.from(state(mode, true), false, options)
            assertEquals(original, enabled.engineFlags(base, options).flags)
        }
    }

    @Test fun browserMayChangeTheAsciiRequestWhenTheViewOpens() {
        val force = EditorInfo.IME_FLAG_FORCE_ASCII
        val original = CapabilityFlags.DefaultFlags
        val raw = CapabilityFlags(original.flags or CapabilityFlag.Password.flag)
        val state = state(KeyboardMode.Pinyin26)
        val ordinary = KeyboardSessionPolicy.from(state, false, 0)
        val ascii = KeyboardSessionPolicy.from(state, false, force)
        assertEquals(raw, ordinary.engineFlags(original, force))
        assertEquals(original, ascii.engineFlags(original, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        assertEquals(original, ordinary.engineFlags(original, 0))
        assertEquals(raw, ordinary.engineFlags(raw, 0))
        assertEquals(raw, ascii.engineFlags(raw, force))
    }

    @Test fun explicitlyEnabledEnglishStillWorksAfterTheUserSelectsItAgain() {
        val state = state(KeyboardMode.Pinyin26, true)
        val pinyin = KeyboardSessionPolicy.from(state, false, 0)
        assertTrue(pinyin.acceptsSubtype("keyboard-us"))
        assertEquals("pinyin", pinyin.engine)
        val next = InputModeCycle.shortNext(state.selectedId, state.enabledIds)
        val english = KeyboardSessionPolicy.from(state.copy(selectedId = requireNotNull(next)), false, 0)
        assertEquals("keyboard-us", english.engine)
        assertEquals(KeyboardMode.English, KeyboardLayouts.textMode(false, false, english.engine, null, null, english.englishEnabled))
        assertEquals(KeyboardMode.Pinyin26, KeyboardLayouts.textMode(false, true, english.engine, null, null, english.englishEnabled))
    }
}
