// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Reject a partial Han conversion with unconsumed input still attached. */
internal object PinyinSpill {
    // The native engine can emit emoji for just the initial consonant before an unparsed v.
    private fun partialSymbol(word: String, code: String): Boolean {
        if (code.length < 5 || 'v' !in code || word.isEmpty() || word[0].code < 0x2000) return false
        val symbol = word.length == 1 && word[0] in '←'..'⇿'
        return (symbol || org.fcitx.fcitx5.android.input.candidates.expanded.CandidateGrid.isEmoji(word)) &&
            org.fcitx.fcitx5.android.data.lexicon.canonicalPinyin(code) != code
    }

    private val latinWords = setOf("app", "wifi", "usb", "ios", "ipad", "iphone", "mac", "pc", "ai", "pdf", "ppt", "vip", "pro", "plus", "web", "android", "tv", "ok", "qq", "id", "api", "cpu", "gpu", "java", "python", "windows", "gpt")

    fun matches(word: String, reading: String): Boolean {
        if (partialSymbol(word, reading)) return true
        if (reading.length < 3 || word.length < 3 || word.none { it in 'a'..'z' }) return false
        if (word.none { it in '一'..'鿿' } || word.any { it !in 'a'..'z' && it !in '一'..'鿿' && it != '\'' && it != ' ' }) return false
        val code = reading.replace("'", "").replace(" ", "").lowercase()
        if (code.any { it !in 'a'..'z' }) return false
        val text = word.replace("'", "").replace(" ", "")
        val head = text.takeWhile { it in 'a'..'z' }
        val tail = text.takeLastWhile { it in 'a'..'z' }
        if (head in latinWords || tail in latinWords) return false
        if (head.isEmpty() && tail.isEmpty()) {
            val mid = text.filter { it in 'a'..'z' }
            return mid.length >= 3 && mid !in latinWords && text.contains(mid) &&
                org.fcitx.fcitx5.android.data.lexicon.canonicalPinyin(code)
                    .indexOf(org.fcitx.fcitx5.android.data.lexicon.canonicalPinyin(mid), 1) in 1 until code.length - mid.length
        }
        fun same(a: Char, b: Char) = a == b || (a == 'u' && b == 'v') || (a == 'v' && b == 'u')
        return (head.length in 2 until code.length && head.indices.all { same(head[it], code[it]) }) ||
            (tail.length in 2 until code.length && tail.indices.all { same(tail[it], code[code.length - tail.length + it]) })
    }
}
