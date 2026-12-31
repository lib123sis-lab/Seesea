// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.*
import org.junit.Test

class EnglishTapPrefixTest {
    private val editor = Any()
    private val prefix = EnglishTapPrefix()
    private fun burst() {
        "abc".forEachIndexed { i, c -> assertNull(prefix.tap(editor, 1, 2, i.toLong(), i * 50L, c, null)) }
    }

    @Test fun outgoingEditorGetsUnshownTapsBeforeFocusCanMove() {
        burst()
        assertEquals("abc", prefix.beforeSwitch(editor, 1, 2, 3, 165, null))
        assertNull(prefix.beforeSwitch(editor, 1, 2, 3, 166, "abc"))
        assertEquals("abc", prefix.preedit(editor, 1, 2, 3, 170, "a", "abc", switching = true))
        assertEquals("abc", prefix.preedit(editor, 1, 2, 3, 185, "ab", "abc", switching = true))
        assertNull(prefix.preedit(editor, 1, 2, 3, 200, "abc", "abc", switching = true))
    }

    @Test fun neverProjectAcrossFocusNavigationEditsOrExistingPreedit() {
        burst()
        assertNull(prefix.beforeSwitch(Any(), 1, 2, 3, 165, null))
        assertNull(prefix.beforeSwitch(editor, 9, 2, 3, 165, null))
        assertNull(prefix.beforeSwitch(editor, 1, 9, 3, 165, null))
        assertNull(prefix.beforeSwitch(editor, 1, 2, 4, 165, null))
        assertNull(prefix.beforeSwitch(editor, 1, 2, 3, 720, null))
        assertNull(prefix.beforeSwitch(editor, 1, 2, 3, 165, "different"))
        assertEquals("abc", prefix.preedit(editor, 1, 2, 2, 185, "a", null))
        assertNull(prefix.beforeSwitch(editor, 1, 2, 3, 190, "abc"))
        prefix.clear()
        assertNull(prefix.beforeSwitch(editor, 1, 2, 3, 195, null))
    }

    @Test fun lateNativePreeditCanShowAlreadyTypedSuffixOnlyOnSameConnection() {
        burst()
        assertEquals("abc", prefix.preedit(editor, 1, 2, 2, 170, "a", null))
        assertEquals("abc", prefix.preedit(editor, 1, 2, 2, 200, "ab", "abc"))
        assertNull(prefix.preedit(editor, 1, 2, 2, 220, "abc", "abc"))
        assertEquals("abcd", prefix.tap(editor, 1, 2, 3, 240, 'd', "abc"))
    }

    @Test fun switchingHasOneExtraNonTextActionButNeverAnEditorChange() {
        burst()
        assertEquals("abc", prefix.preedit(editor, 1, 2, 3, 200, "a", null, switching = true))
        assertNull(prefix.preedit(Any(), 1, 2, 3, 210, "ab", "abc", switching = true))
        assertNull(prefix.preedit(editor, 1, 2, 3, 210, "ab", "abc", switching = true))
    }

    @Test fun echoMayNotCrossEditsSessionsTimeoutOrNativeSubstitution() {
        burst()
        assertNull(prefix.preedit(editor, 1, 2, 2, 150, "A", null))
        burst()
        assertNull(prefix.preedit(editor, 2, 2, 2, 150, "a", null))
        burst()
        assertNull(prefix.preedit(editor, 1, 3, 2, 150, "a", null))
        burst()
        assertNull(prefix.preedit(editor, 1, 2, 3, 150, "a", null))
        burst()
        assertNull(prefix.preedit(editor, 1, 2, 2, 900, "a", null))
        burst()
        assertNull(prefix.preedit(editor, 1, 2, 2, 130, "a", "old"))
        burst()
        prefix.clear()
        assertNull(prefix.preedit(editor, 1, 2, 2, 130, "a", null))
    }
}
