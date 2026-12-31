// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.junit.Assert.*
import org.junit.Test

class KeyboardSelectionIntentTest {
    private val english = KeyboardMode.English
    private val full = KeyboardMode.Pinyin26
    private val nine = KeyboardMode.Pinyin9
    private val ids = listOf(english.id, full.id, nine.id)

    @Test fun chooseBeforeChangingEditorDoesNotRequireAnEarlyStoreWrite() {
        val intent = KeyboardSelectionIntent()
        intent.request(english, full)
        assertEquals(full, intent.resolve(english, ids))
        assertEquals(full, intent.resolve(english, ids))
        intent.complete(full)
        assertEquals(english, intent.resolve(english, ids))
    }

    @Test fun disabledOrReplacedSelectionNeverResurrects() {
        val intent = KeyboardSelectionIntent()
        intent.request(full, english)
        assertEquals(full, intent.resolve(full, ids - english.id))
        assertEquals(full, intent.resolve(full, ids))
        intent.request(full, english)
        assertEquals(nine, intent.resolve(nine, ids))
        assertEquals(full, intent.resolve(full, ids))
    }

    @Test fun previousCompletionCannotEraseANewerRequest() {
        val intent = KeyboardSelectionIntent()
        intent.request(english, full)
        intent.request(full, nine)
        intent.complete(full)
        assertTrue(intent.awaiting(nine))
        assertEquals(nine, intent.resolve(english, ids))
        intent.request(nine, english)
        assertFalse(intent.awaiting(nine))
        assertEquals(english, intent.resolve(english, ids))
    }
}
