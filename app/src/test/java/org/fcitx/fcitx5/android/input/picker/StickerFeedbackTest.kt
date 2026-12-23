// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine
import org.junit.Assert.*
import org.junit.Test

class StickerFeedbackTest {
    @Test fun onlyClaimTheSuccessfulDestinations() {
        assertEquals(R.string.sticker_saved_both, StickerFeedback.message(true, true))
        assertEquals(R.string.sticker_saved_system, StickerFeedback.message(true, false))
        assertEquals(R.string.sticker_saved_history, StickerFeedback.message(false, true))
        assertEquals(R.string.sticker_copy_failed, StickerFeedback.message(false, false))
    }

    @Test fun imageOnlyHistoryIsVisible() {
        assertFalse(ClipboardStateMachine.empty(true, 0, true))
        assertFalse(ClipboardStateMachine.empty(true, 1, false))
        assertFalse(ClipboardStateMachine.empty(false, 0, false))
        assertTrue(ClipboardStateMachine.empty(true, 0, false))
    }
}
