// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class EnglishSplitCommitTest {
    @Test fun fragments() {
        for ((before,key) in listOf("3" to ".", "12" to ":", "1" to ",", "https" to ":",
            "www" to ".", "user@example" to ".", "https://example" to ".",
            "" to "iPhone", "" to "foo_bar", "" to "eBay", "" to "test@host.com")) {
            assertEquals(key, EnglishHabit.apply(key,before,EnglishHabit.CAP_SENTENCES))
        }
    }
    @Test fun boundaries() {
        assertEquals("for",EnglishHabit.apply("for","e.g. ",EnglishHabit.CAP_SENTENCES))
        assertEquals("Next",EnglishHabit.apply("next","Done. ",EnglishHabit.CAP_SENTENCES))
        assertEquals(", ",EnglishHabit.apply(",","hello",EnglishHabit.CAP_SENTENCES))
    }
}
