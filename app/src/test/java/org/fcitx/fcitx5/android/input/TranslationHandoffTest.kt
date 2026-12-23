// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.*
import org.junit.Test

class TranslationHandoffTest {
    @Test fun onlyMatchingCompositionAtCursorCanMove() {
        assertTrue(TranslationHandoff.ownsSpan(5, 10, 10, 10, "nihao", "nihao"))
        assertFalse(TranslationHandoff.ownsSpan(5, 10, 10, 10, "nihao", "ninha"))
        assertFalse(TranslationHandoff.ownsSpan(5, 10, 10, 11, "nihao", "nihao"))
        assertFalse(TranslationHandoff.ownsSpan(5, 10, 9, 9, "nihao", "nihao"))
        assertFalse(TranslationHandoff.ownsSpan(5, 10, 10, 10, "nihao", null))
        assertFalse(TranslationHandoff.ownsSpan(5, 5, 5, 5, "", ""))
    }
}
