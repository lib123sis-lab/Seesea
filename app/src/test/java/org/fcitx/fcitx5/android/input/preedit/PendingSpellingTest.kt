// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingSpellingTest {
    private fun replay(
        from: String = "pinyin", active: Boolean = true, typed: String = "nizaihangzhouma",
        raw: String = "ni zai", cursor: Int = -1, erased: String = "",
        live: Boolean = true
    ) = PendingSpelling.awaitingPanel(from, active, typed, raw, cursor, erased, live)

    @Test fun firstAnnouncementAndStatusReplayAreNotFullAcknowledgements() {
        assertTrue(replay(from = "", raw = ""))
        assertTrue(replay(from = "", raw = "n"))
        assertTrue(replay(cursor = 6))
        assertTrue(replay(typed = "changjuekuiqian", raw = "chang jue"))
        assertTrue(replay(typed = "woqu", raw = "wo"))
    }

    @Test fun aRealModeChangeOrExpiredPreviewIsNotAReplay() {
        assertFalse(replay(from = "shuangpin"))
        assertFalse(replay(from = "keyboard-us"))
        assertFalse(replay(active = false))
        assertFalse(replay(live = false))
    }

    @Test fun aReplayCannotProtectAnEditOrAnUnrelatedPanel() {
        assertFalse(replay(typed = "", raw = ""))
        assertFalse(replay(raw = "ni zai hang zhou ma"))
        assertFalse(replay(raw = "ni zai hang zhou ma a"))
        assertFalse(replay(raw = "ni hao"))
        assertFalse(replay(raw = "你 zai"))
        assertFalse(replay(raw = "ni'zai"))
        assertFalse(replay(erased = "nizaihangzhouman"))
        assertFalse(replay(cursor = 1))
    }
}
