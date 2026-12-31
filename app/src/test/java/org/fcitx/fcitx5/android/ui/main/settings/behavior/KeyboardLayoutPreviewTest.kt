// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardLayoutPreviewTest {
    @Test fun previewsMatchRealPressAndSecondaryActions() {
        val latin = previewLetters(false)
        val german = previewLetters(true)
        assertEquals("Y", latin[0][5].character)
        assertEquals("Z", latin[2][0].character)
        assertEquals("Z", german[0][5].character)
        assertEquals("Y", german[2][0].character)
        assertEquals("Ü", german[0].last().character)
        assertEquals("ÖÄ", german[1].takeLast(2).joinToString("") { it.character })
        assertEquals("ß", german[1][1].punctuation)
        for (letter in (latin + german).flatten()) {
            val press = letter.behaviors.filterIsInstance<KeyDef.Behavior.Press>().single()
            val swipe = letter.behaviors.filterIsInstance<KeyDef.Behavior.Swipe>().single()
            assertEquals(letter.character, (press.action as KeyAction.FcitxKeyAction).act)
            assertEquals(letter.punctuation, (swipe.action as KeyAction.FcitxKeyAction).act)
            val popup = letter.popup!!.filterIsInstance<KeyDef.Popup.AltPreview>().single()
            assertEquals(letter.punctuation, popup.alternative)
        }
    }
}
