// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorIdentityTest {
    @Test fun sameSpellingAndEqualObjectsDoNotAuthorizeAnotherEditor() {
        val editor = String(charArrayOf('a'))
        val owner = EditorIdentity(1, 2, editor)
        assertTrue(owner.matches(1, 2, editor))
        assertTrue(owner.matches(EditorIdentity(1, 2, editor)))
        assertFalse(owner.matches(1, 2, String(charArrayOf('a'))))
        assertFalse(owner.matches(2, 2, editor))
        assertFalse(owner.matches(1, 3, editor))
        assertFalse(owner.matches(1, 2, null))
        assertFalse(EditorIdentity(1, 2, null).matches(EditorIdentity(1, 2, null)))
    }
}
