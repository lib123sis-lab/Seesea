// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.keyboard.PairedPunctuation as P
import org.junit.Assert.*
import org.junit.Test

class PairedPunctuationTest {
    private class Editor(var text:String="",var cursor:Int=0,var offset:Int=0):P.Editor {
        var end=cursor;var active=true;var supported=true;var reads=0;var commits=0
        var moves=0;var failCommit=false;var changeOnRead=0;var changed=false;var composing=false
        var moveAfterCommit=false;var failFinalMove=false;var throwsAfterCommit=false
        override fun current()=active
        override fun snapshot():P.Snapshot? {
            reads++
            if(throwsAfterCommit&&commits>0)error("editor closed")
            if(changeOnRead==reads){text+="x";changed=true}
            return P.Snapshot(text,offset,cursor,end,composing)
        }
        override fun select(position:Int):Boolean {
            moves++
            if(!supported||(failFinalMove&&commits>0))return false
            cursor=position-offset;end=cursor;return true
        }
        override fun commit(value:String, expected:P.Snapshot):Boolean {
            commits++;if(failCommit)return false
            text=text.substring(0,cursor)+value+text.substring(end);cursor+=value.length;end=cursor
            if(moveAfterCommit){cursor=0;end=0}
            return true
        }
    }
    @Test fun thirtyFiveExactTextAndCursorCases() {
        var cases=0
        for((open,close) in listOf("“" to "”","‘" to "’","《" to "》","（" to "）","【" to "】")) {
            for(prefix in listOf("","中文","👩🏽‍💻","v0.5.8 ","《嵌套》","\n第二行")) {
                val e=Editor(prefix+"后文",prefix.length)
                assertTrue(P.apply(open,true,e))
                assertEquals(prefix+open+close+"后文",e.text);assertEquals(prefix.length+open.length,e.cursor)
                assertEquals(1,e.commits);cases++
            }
            val pair=Editor("前后",1)
            assertTrue(P.apply(open+close,true,pair));assertEquals("前"+open+close+"后",pair.text)
            assertEquals(2,pair.cursor);cases++
        }
        assertEquals(35,cases)
    }
    @Test fun existingCloserIsNotDuplicated() {
        for((open,close) in listOf("“" to "”","‘" to "’","《" to "》","（" to "）","【" to "】")) {
            for(input in listOf(open,open+close)) {
                val e=Editor("前${close}后",1);assertTrue(P.apply(input,true,e))
                assertEquals("前${open}${close}后",e.text);assertEquals(2,e.cursor)
            }
            val e=Editor("前${close}后",1);assertTrue(P.apply(close,true,e))
            assertEquals("前${close}后",e.text);assertEquals(2,e.cursor);assertEquals(0,e.commits)
        }
    }
    @Test fun unchangedPlainTextNeverReadsEditor() {
        for(text in listOf("——","Dr.","3.14","v0.5.8","www.example.com","a@test.com","ChatGPT-6","“已有内容”","粘贴《完整》","(",")","[","]")) {
            val e=Editor();assertFalse(P.apply(text,true,e));assertEquals(0,e.reads)
        }
        val e=Editor();assertFalse(P.apply("“",false,e));assertEquals(0,e.reads)
    }
    @Test fun unsafeSelectionAndCompositionFallBackBeforeWrite() {
        val selected=Editor("不应丢失",0);selected.end=4
        val bad=Editor("abc",-1)
        val composing=Editor("ni",2);composing.composing=true
        val unsupported=Editor();unsupported.supported=false
        val changed=Editor();changed.changeOnRead=2
        val hidden=Editor();hidden.active=false
        for(e in listOf(selected,bad,composing,unsupported)) {
            assertFalse(P.apply("《",true,e));assertEquals(0,e.commits)
        }
        for(e in listOf(changed,hidden)){assertTrue(P.apply("《",true,e));assertEquals(0,e.commits)}
    }
    @Test fun offsetIsGlobalAndSurrogateInteriorRejected() {
        val e=Editor("👩后",2,1000);assertTrue(P.apply("《",true,e))
        assertEquals("👩《》后",e.text);assertEquals(3,e.cursor)
        val bad=Editor("👩后",1);assertFalse(P.apply("《",true,bad));assertEquals(0,bad.commits)
        val overflow=Editor("x",1,Int.MAX_VALUE);assertFalse(P.apply("《",true,overflow))
    }
    @Test fun failedOrUncertainCommitNeverRetriesOrMovesCursor() {
        for(mode in 0..3) {
            val e=Editor("保留",1)
            e.failCommit=mode==0;e.moveAfterCommit=mode==1;e.failFinalMove=mode==2;e.throwsAfterCommit=mode==3
            assertTrue(P.apply("“",true,e));assertEquals(1,e.commits)
            if(mode==1)assertEquals(0,e.cursor)
            if(mode==2)assertEquals(3,e.cursor)
        }
    }
}
