// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

internal object VoiceMeaningGuard {
    /** Neural punctuation may insert marks, never substitute, remove or reorder the transcript. */
    fun preserves(text: String, result: String): Boolean {
        var i = 0
        var inserted = false
        for (ch in result) {
            if (i < text.length && text[i] == ch) {
                i++
                inserted = false
                continue
            }
            if (i == 0 || inserted || ch !in "，。！？；、：,.!?;:") return false
            if (i == text.length && text.last() in "。！？；、，：,.!?;:") return false
            if (i < text.length) {
                val left = text[i - 1]
                val right = text[i]
                if (left !in '㐀'..'鿿' || right !in '㐀'..'鿿') return false
                if (left in "不没别无未非禁止零一二三四五六七八九十百千万亿两" ||
                    right in "零一二三四五六七八九十百千万亿两点分元年月日") return false
            }
            inserted = true
        }
        return i == text.length
    }
}
