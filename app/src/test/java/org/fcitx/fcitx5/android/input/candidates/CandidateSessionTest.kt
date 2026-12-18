/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateSessionTest {

    private fun items(vararg texts: String) =
        texts.mapIndexed { index, text ->
            CandidateSession.Item(text, CandidateSession.Origin.NINE_KEY_LOCAL, index)
        }

    @Test
    fun beginInvalidatesPreviousToken() {
        val session = CandidateSession()
        val first = session.begin("249", "bhy", items("不好用"))
        val second = session.begin("249", "bhy", items("不好用", "不还用"))
        assertFalse(session.isLive(first.token))
        assertTrue(session.isLive(second.token))
        // A tap that belonged to the first render must not commit.
        assertNull(session.commit(first.token, 0))
        assertEquals(1, session.staleTaps)
    }

    @Test
    fun commitReturnsTheVisibleItem() {
        val session = CandidateSession()
        val snapshot = session.begin("249", "bhy", items("不好用", "不还用"))
        val item = session.commit(snapshot.token, 1)
        assertNotNull(item)
        assertEquals("不还用", item!!.text)
        assertEquals(CandidateSession.Origin.NINE_KEY_LOCAL, item.origin)
        assertEquals(1, session.acceptedCommits)
    }

    @Test
    fun commitByTextDetectsRerenderedStrip() {
        val session = CandidateSession()
        val snapshot = session.begin("249", "bhy", items("不好用"))
        // The strip re-rendered with a different page before the tap landed.
        session.begin("249", "bhy", items("不还", "不换"))
        assertNull(session.commit(snapshot.token, "不好用"))
    }

    @Test
    fun clearMakesEveryTokenStale() {
        val session = CandidateSession()
        val snapshot = session.begin("43", "he", items("和谐", "河蟹"))
        session.clear()
        assertNull(session.commit(snapshot.token, 0))
        assertTrue(session.current().isEmpty())
        assertEquals(null, session.current().code)
    }

    @Test
    fun extraOriginsRoundTripThroughSession() {
        val session = CandidateSession()
        val extra = listOf(
            CandidateSession.Item("张三", CandidateSession.Origin.CONTACT, 0),
            CandidateSession.Item("会议纪要", CandidateSession.Origin.CLIPBOARD, 1),
            CandidateSession.Item("😊", CandidateSession.Origin.EMOJI, 2),
        )
        val snapshot = session.begin("zhangsan", "zs", extra)
        assertEquals(3, snapshot.items.size)
        assertEquals(CandidateSession.Origin.CONTACT, snapshot.items[0].origin)
        assertEquals(CandidateSession.Origin.CLIPBOARD, snapshot.items[1].origin)
        assertEquals(CandidateSession.Origin.EMOJI, snapshot.items[2].origin)
        assertEquals("😊", session.commit(snapshot.token, 2)!!.text)
        assertFalse(session.isLive(snapshot.token))
    }

    @Test
    fun outOfRangeIndexIsStaleNotCrash() {
        val session = CandidateSession()
        val snapshot = session.begin("43", "he", items("和谐"))
        assertNull(session.commit(snapshot.token, 7))
        assertEquals(1, session.staleTaps)
    }

    @Test
    fun zeroTokenNeverCommits() {
        val session = CandidateSession()
        session.begin("43", "he", items("和谐"))
        assertNull(session.commit(0L, 0))
    }

    @Test
    fun indexOfTextIsExactMatch() {
        val snapshot = CandidateSession()
            .begin("43", "he", items("和谐", "河蟹"))
        assertEquals(1, snapshot.indexOf("河蟹"))
        assertEquals(-1, snapshot.indexOf("河"))
    }
}
