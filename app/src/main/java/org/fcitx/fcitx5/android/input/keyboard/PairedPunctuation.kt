// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

/** Explicit keyboard symbols only: never run on pasted text, candidates, or native commits. */
internal object PairedPunctuation {
    private val pairs=mapOf("“" to "”","‘" to "’","《" to "》","（" to "）","【" to "】")
    data class Snapshot(val text:String,val offset:Int,val start:Int,val end:Int,val composing:Boolean=false) {
        fun valid():Boolean = !composing && text.length<=8192 && offset>=0 && start==end &&
            start in 0..text.length && offset.toLong()+text.length+2<=Int.MAX_VALUE &&
            !(start>0 && start<text.length && text[start-1].isHighSurrogate() && text[start].isLowSurrogate())
    }
    interface Editor {
        fun current():Boolean
        fun snapshot():Snapshot?
        fun select(position:Int):Boolean
        fun commit(value:String, expected:Snapshot):Boolean
    }
    /** false permits the caller's original literal commit. Once a write is attempted never retry it. */
    fun apply(input:String, enabled:Boolean, editor:Editor):Boolean {
        if(!enabled) return false
        val opening=pairs.entries.firstOrNull { input==it.key || input==it.key+it.value }
        if(opening==null && input !in pairs.values) return false
        var attempted=false
        try {
            if(!editor.current()) return true
            val before=editor.snapshot()?.takeIf {it.valid()} ?: return false
            if(!editor.current()) return true
            // Probe only the existing caret; unsupported selection never gets an added closer.
            if(!editor.select(before.offset+before.start)) return false
            if(!editor.current() || editor.snapshot()!=before) return true
            val next=before.text.substring(before.start)
            if(opening==null && next.startsWith(input)) {
                attempted=true
                editor.select(before.offset+before.start+input.length)
                return true
            }
            val value=when {
                opening==null -> return false
                next.startsWith(opening.value) -> opening.key
                else -> opening.key+opening.value
            }
            attempted=true
            if(!editor.commit(value,before) || !editor.current()) return true
            val after=editor.snapshot() ?: return true
            val expected=before.copy(text=before.text.substring(0,before.start)+value+next,
                start=before.start+value.length,end=before.end+value.length)
            // An editor may transform input or move selection. Never guess a range or undo its work.
            if(after!=expected) return true
            editor.select(before.offset+before.start+opening.key.length)
            return true
        } catch(_: Exception) {
            return attempted // Uncertain writes are never replayed, deleted or rolled back.
        }
    }
}
