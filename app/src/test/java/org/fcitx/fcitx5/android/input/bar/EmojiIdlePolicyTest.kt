package org.fcitx.fcitx5.android.input.bar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiIdlePolicyTest {
    @Test fun onlyEligibleIdleOffersReplaceAutomaticToolbar() {
        assertTrue(EmojiIdlePolicy.show(true, true, false, false, false, false, false, false))
        assertFalse(EmojiIdlePolicy.show(false, true, false, false, false, false, false, false))
        assertFalse(EmojiIdlePolicy.show(true, false, false, false, false, false, false, false))
        assertFalse(EmojiIdlePolicy.show(true, true, true, false, false, false, false, false))
        assertFalse(EmojiIdlePolicy.show(true, true, false, true, false, false, false, false))
        assertFalse(EmojiIdlePolicy.show(true, true, false, false, true, false, false, false))
        assertFalse(EmojiIdlePolicy.show(true, true, false, false, false, true, false, false))
        assertFalse(EmojiIdlePolicy.show(true, true, false, false, false, false, true, false))
        assertFalse(EmojiIdlePolicy.show(true, true, false, false, false, false, false, true))
    }
}
