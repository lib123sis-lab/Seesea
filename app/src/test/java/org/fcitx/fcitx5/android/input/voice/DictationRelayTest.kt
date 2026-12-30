// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class DictationRelayTest {
    @Test fun retryUsesTheValidatedFirstLegOnlyForTheSameUtterance() {
        val relay = DictationRelay()
        val id = relay.begin("我会通知您。")
        assertNull(relay.preview(id, "我会通知您。"))
        assertFalse(relay.remember(id, "我会通知您。"))
        assertTrue(relay.remember(id, "I will notify you."))
        assertNull(relay.preview(id, "I will"))
        assertEquals("我会", relay.preview(id, "我会"))
        assertTrue(relay.finish(id, false))
        assertFalse(relay.current(id))
        val retry = relay.begin("我会通知您。")
        assertEquals("I will notify you.", relay.english(retry))
        assertNull(relay.preview(id, "旧结果"))
        assertFalse(relay.finish(id, true))
        assertEquals("我会通知您。", relay.preview(retry, "我会通知您。"))
        assertTrue(relay.finish(retry, true))
        assertFalse(relay.finish(retry, true))
        assertNull(relay.english(relay.begin("我会通知您。")))
    }

    @Test fun staleRepliesCannotCrossBoundaries() {
        val relay = DictationRelay()
        val a = relay.begin("今天见。")
        assertTrue(relay.remember(a, "See you today."))
        val b = relay.begin("明天见。")
        assertNull(relay.english(b))
        assertFalse(relay.remember(a, "Yesterday."))
        assertFalse(relay.finish(a, false))
        assertTrue(relay.remember(b, "See you tomorrow."))
        assertTrue(relay.finish(b, false))
        relay.clear()
        assertNull(relay.english(relay.begin("明天见。")))
    }
}
