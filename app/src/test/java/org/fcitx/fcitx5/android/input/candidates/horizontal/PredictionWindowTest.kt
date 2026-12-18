/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.ranking.PredictionOptions
import org.junit.Assert.*
import org.junit.Test
class PredictionWindowTest {
    @Test fun partialCommitOfRepeatedInterjectionRestoresToolbar() {
        assertTrue(PredictionOptions.finishesRepeat("哈") { "哈哈" })
        assertFalse(PredictionOptions.finishesRepeat("哈") { "你哈" })
        assertFalse(PredictionOptions.finishesRepeat("哈") { null })
        assertFalse(PredictionOptions.finishesRepeat("哈") { "哈" })
        assertFalse(PredictionOptions.finishesRepeat("好") { error("unexpected editor read") })
    }

    @Test fun expiresAtThirtySecondsFromCommit() {
        val w=PredictionWindow(); val c=Any(); val t=w.begin(1,7,c,100)
        assertTrue(w.complete(t,1,7,c,500,true,listOf("天气")))
        assertEquals(listOf("天气"),w.current(1,7,c,30_099,true))
        assertTrue(w.current(1,7,c,30_100,true).isEmpty())
    }
    @Test fun expiredOrInvalidatedWorkerCannotPublish() {
        val w=PredictionWindow(); val a=Any(); val b=Any(); val t=w.begin(1,7,a,100)
        assertFalse(w.complete(t,1,7,a,30_100,true,listOf("词")))
        val u=w.begin(1,7,a,31_000)
        assertFalse(w.complete(u,2,7,a,31_001,true,listOf("词")))
        assertFalse(w.complete(u,1,8,a,31_001,true,listOf("词")))
        assertFalse(w.complete(u,1,7,b,31_001,true,listOf("词")))
        assertFalse(w.complete(u,1,7,a,31_001,false,listOf("词")))
        w.cancel(); assertFalse(w.complete(u,1,7,a,31_001,true,listOf("词")))
    }
    @Test fun newerRequestSupersedesOldAndRewindIsRejected() {
        val w=PredictionWindow();val a=Any();val old=w.begin(1,7,a,100);val next=w.begin(1,7,a,110)
        assertFalse(w.complete(old,1,7,a,120,true,listOf("旧")))
        assertFalse(w.complete(next,1,7,a,109,true,listOf("新")))
        assertTrue(w.complete(next,1,7,a,120,true,listOf("新")))
        assertTrue(w.current(2,7,a,121,true).isEmpty())
    }
    @Test fun editorMoveOrPasswordClearsCurrentWords() {
        val w=PredictionWindow();val a=Any();val t=w.begin(1,7,a,100)
        assertTrue(w.complete(t,1,7,a,101,true,listOf("词")))
        assertTrue(w.current(1,8,a,102,true).isEmpty())
        val t2=w.begin(1,8,a,103);assertTrue(w.complete(t2,1,8,a,104,true,listOf("词")))
        assertTrue(w.current(1,8,a,105,false).isEmpty())
        assertTrue(w.current(1,8,a,106,true).isEmpty())
    }
    @Test fun returnedCandidatesAreDistinctAndBounded() {
        val w=PredictionWindow();val a=Any();val t=w.begin(1,0,a,10)
        assertTrue(w.complete(t,1,0,a,11,true,listOf("甲","甲","", "乙","丙","丁")))
        assertEquals(listOf("甲","乙","丙"),w.current(1,0,a,12,true))
    }
}
