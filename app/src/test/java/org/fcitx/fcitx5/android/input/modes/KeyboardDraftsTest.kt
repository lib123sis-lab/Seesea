// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardDraftsTest {
    @Test fun layoutsOwnTheirOriginalKeysWithoutTranscoding() {
        val drafts = KeyboardDrafts()
        val samples = mapOf("26" to "xi'an", "9" to "9426", "xiaohe" to "nihc",
            "ziranma" to "nikk", "microsoft" to "j;")
        for ((layout, keys) in samples) drafts.save(12, layout, keys)
        assertEquals("", drafts.get(12, "en"))
        for ((layout, keys) in samples) assertEquals(keys, drafts.get(12, layout))
        drafts.save(12, "26", "")
        assertEquals("", drafts.get(12, "26"))
        assertEquals("9426", drafts.get(12, "9"))
        drafts.clear()
        for (layout in samples.keys) assertEquals("", drafts.get(12, layout))
    }

    @Test fun aNewEditorCanNeverReviveAnEarlierDraft() {
        val drafts = KeyboardDrafts()
        drafts.save(12, "26", "nihao")
        assertEquals("", drafts.get(13, "26"))
        assertEquals("", drafts.get(12, "26"))
        drafts.save(14, "9", "9426")
        drafts.save(15, "26", "zhe")
        assertEquals("", drafts.get(15, "9"))
    }
}
