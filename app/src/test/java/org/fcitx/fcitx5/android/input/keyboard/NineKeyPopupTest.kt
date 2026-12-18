// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class NineKeyPopupTest {
    @Test fun allNineKeysUseExplicitPopupChoices() {
        val expected = listOf("01", "2abc", "3def", "4ghi", "5jkl", "6mno", "7pqrs", "8tuv", "9wxyz")
        val actual = NineKeySentenceKeyboard.Layout.take(3).flatMap { row ->
            row.take(3).map { key ->
                val popup = requireNotNull(key.popup).filterIsInstance<KeyDef.Popup.Keyboard>().single()
                requireNotNull(popup.keys).joinToString("")
            }
        }
        assertEquals(expected, actual)
    }

    @Test fun backspaceRetainsPrefixesUntilLastDigit() {
        val buffer = NineKeySessionBuffer()
        buffer.mirror("64426")
        for (expected in listOf("6442", "644", "64", "6", "")) {
            assertEquals(true, buffer.backspace())
            assertEquals(expected, buffer.digits)
        }
        assertEquals(false, buffer.backspace())
    }

}
