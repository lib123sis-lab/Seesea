// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

/** Reparse the unconfirmed keys after every edit so delete removes one component. */
internal object EastAsianText {
    private const val L = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val V = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private const val T = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
    private val pairs = ("ㅗㅏㅘ ㅗㅐㅙ ㅗㅣㅚ ㅜㅓㅝ ㅜㅔㅞ ㅜㅣㅟ ㅡㅣㅢ " +
        "ㄱㅅㄳ ㄴㅈㄵ ㄴㅎㄶ ㄹㄱㄺ ㄹㅁㄻ ㄹㅂㄼ ㄹㅅㄽ ㄹㅌㄾ ㄹㅍㄿ ㄹㅎㅀ ㅂㅅㅄ")
        .split(' ').associate { it.take(2) to it.last() }
    // Compound keys split like a pair entered separately before a following vowel.
    private val components = pairs.entries.associate { it.value to it.key }
    fun koreanBackspace(keys: String): String =
        keys.dropLast(1) + keys.lastOrNull()?.let { components[it]?.take(1) }.orEmpty()

    fun korean(keys: String): String = buildString {
        val raw = if (keys.none { it in components }) keys else buildString {
            for (key in keys) append(components[key] ?: key.toString())
        }
        var i = 0
        fun at(pos: Int) = raw.getOrNull(pos) ?: '_'
        while (i < raw.length) {
            val lead = L.indexOf(raw[i])
            if (lead < 0 || at(i+1) !in V) {
                val vowel = if (raw[i] in V) pairs["${raw[i]}${at(i+1)}"] else null
                if (vowel == null) append(raw[i++]) else {
                    append(vowel)
                    i += 2
                }
                continue
            }
            i++
            var vowel = raw[i++]
            pairs["$vowel${at(i)}"]?.let { vowel = it; i++ }
            var tail = ' '
            if (T.indexOf(at(i)) > 0 && at(i+1) !in V) {
                tail = raw[i++]
                if (at(i+1) !in V) pairs["$tail${at(i)}"]?.let { tail = it; i++ }
            }
            append((0xac00 + (lead * 21 + V.indexOf(vowel)) * 28 + T.indexOf(tail)).toChar())
        }
    }

    private val kana = buildMap {
        for ((prefix, letters) in listOf("" to "あいうえお", "k" to "かきくけこ", "g" to "がぎぐげご",
            "s" to "さしすせそ", "z" to "ざじずぜぞ", "t" to "たちつてと", "d" to "だぢづでど",
            "n" to "なにぬねの", "h" to "はひふへほ", "b" to "ばびぶべぼ", "p" to "ぱぴぷぺぽ",
            "m" to "まみむめも", "r" to "らりるれろ", "y" to "やいゆいよ", "w" to "わゐうゑを",
            "x" to "ぁぃぅぇぉ", "l" to "ぁぃぅぇぉ")) {
            "aiueo".forEachIndexed { i, v -> put(prefix + v, letters[i].toString()) }
        }
        for ((key, head) in "きぎしじちにひびぴみり".zip("kgsztnhbpmr")) {
            "auo".forEachIndexed { i, v -> put("${head}y$v", "$key${"ゃゅょ"[i]}") }
        }
        for ((prefix, head) in listOf("sh" to "し","ch" to "ち","j" to "じ","jy" to "じ","f" to "ふ","v" to "ゔ")) {
            "aiueo".forEachIndexed { i, v ->
                val suffix = if (prefix in listOf("f","v")) "ぁぃぅぇぉ" else "ゃぃゅぇょ"
                put(prefix + v, head + suffix[i])
            }
        }
        for (entry in "shiし chiち tsuつ fuふ jiじ n'ん xtsuっ ltsuっ xtuっ ltuっ vuゔ".split(' '))
            put(entry.dropLast(1), entry.last().toString())
    }

    fun japanese(raw: String): String = buildString {
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            val next = raw.getOrNull(i+1)
            if (c == 'n' && (next == null || next !in "aiueoy'")) {
                append('ん')
                i += if (next == 'n' && raw.getOrNull(i+2)?.let { it in "aiueoy" } != true) 2 else 1
            } else if (c == next && c in "bcdfghjkmprstz") {
                append('っ')
                i++
            } else {
                val match = (minOf(4, raw.length-i) downTo 1).firstOrNull { raw.substring(i,i+it) in kana }
                if (match == null) append(raw[i++])
                else {
                    append(kana[raw.substring(i,i+match)])
                    i += match
                }
            }
        }
    }
    fun katakana(text: String) = text.map { if (it in 'ぁ'..'ゖ') it + 96 else it }.joinToString("")
}
