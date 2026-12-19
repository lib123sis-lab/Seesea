// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.picker

import org.junit.Assert.*
import org.junit.Test

class PickerKeyPolicyTest {
    @Test fun digitsSurviveLegacyHidesAtTheirOriginalPositions() {
        val keys = "1234567890１２３４５６７８９０".map { it.toString() }
        assertTrue(keys.all(PickerKeyPolicy::isDigit))
        val hidden = (keys + "!").toSet()
        assertEquals(keys + "?", PickerKeyPolicy.visible(keys + listOf("!", "?"), hidden))
    }

    @Test fun emojiAndOtherSymbolsKeepTheirActions() {
        val items = listOf("1️⃣", "#", "!", "12", "😊", "①")
        assertFalse(items.any(PickerKeyPolicy::isDigit))
        assertTrue(PickerKeyPolicy.visible(items, items.toSet()).isEmpty())
        assertEquals(items, PickerKeyPolicy.visible(items, emptySet()))
    }
}
