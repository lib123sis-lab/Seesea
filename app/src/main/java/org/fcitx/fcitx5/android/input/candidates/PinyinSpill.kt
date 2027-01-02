// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.canonicalPinyin

/** Reject a partial Han conversion with unconsumed input still attached. */
internal object PinyinSpill {
    // The native engine can emit emoji for just the initial consonant before an unparsed v.
    private fun partialSymbol(word: String, code: String): Boolean {
        if (code.length < 5 || 'v' !in code || word.isEmpty() || word[0].code < 0x2000) return false
        val symbol = word.length == 1 && word[0] in '←'..'⇿'
        return (symbol || org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid.isEmoji(word)) &&
            canonicalPinyin(code) != code
    }

    private val latinWords = setOf("app", "wifi", "usb", "ios", "ipad", "iphone", "mac", "pc", "ai", "pdf", "ppt", "vip", "pro", "plus", "web", "android", "tv", "ok", "qq", "id", "api", "cpu", "gpu", "java", "python", "windows", "gpt")

    fun matches(word: String, reading: String): Boolean {
        if (partialSymbol(word, reading)) return true
        if (reading.length < 3 || word.length < 3 || word.none { it in 'a'..'z' }) return false
        if (word.none { it in '㐀'..'鿿' } || word.any { it !in 'a'..'z' && it !in '㐀'..'鿿' && it != '\'' && it != ' ' }) return false
        val code = reading.replace("'", "").replace(" ", "").lowercase()
        if (code.any { it !in 'a'..'z' }) return false
        val text = word.replace("'", "").replace(" ", "")
        fun same(a: Char, b: Char) = a == b || (a == 'u' && b == 'v') || (a == 'v' && b == 'u')
        // Check each contiguous run separately. An allowed product name must not
        // hide unconverted input elsewhere or get concatenated with another run.
        var end = 0
        while (end < text.length) {
            val start = end
            if (text[end++] !in 'a'..'z') continue
            while (end < text.length && text[end] in 'a'..'z') end++
            if (end - start !in 2 until code.length) continue
            val run = text.substring(start, end)
            if (run in latinWords) continue
            if (start == 0 || end == text.length) {
                val offset = if (start == 0) 0 else code.length - run.length
                if (run.indices.all { same(run[it], code[offset + it]) }) return true
            } else if (run.length >= 3 &&
                canonicalPinyin(code).indexOf(canonicalPinyin(run), 1) in 1 until code.length - run.length
            ) return true
        }
        return false
    }
}
