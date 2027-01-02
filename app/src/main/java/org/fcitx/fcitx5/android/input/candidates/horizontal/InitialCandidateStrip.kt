// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.HiddenCandidateRules

/** Keep native selections and fill sparse cold starts. Only explicit emoji shortcuts survive. */
internal object InitialCandidateStrip {
    private val defaults = mapOf(
        'a' to "啊阿爱安按昂哎暗", 'b' to "不把吧被比别本并", 'c' to "才从出吃次成错车",
        'd' to "的到都对大但多得", 'e' to "额嗯饿而二儿恶耳", 'f' to "发分方放反非饭飞",
        'g' to "个给过跟刚更该搞", 'h' to "好还和会很后回话", 'j' to "就家见几进叫今觉",
        'k' to "看可开快口空卡靠", 'l' to "了来里两老啦连路", 'm' to "吗没嘛买么们明慢",
        'n' to "你那能呢年哪拿难", 'o' to "哦噢喔欧偶藕鸥殴", 'p' to "跑怕拍平陪朋片票",
        'q' to "去前请起钱全亲却", 'r' to "人让日如认然热入", 's' to "是说上时谁事三送",
        't' to "他她天太听挺同它", 'w' to "我为问完外玩无万", 'x' to "想下行小先现新学",
        'y' to "有一要也用又已以", 'z' to "在这怎真做再走最"
    )

    // Reuse the ordinary first-letter row while the native panel is still empty.
    // PendingWordPage has three independent selection tickets. i/u/v remain
    // available to the engine's special input modes.
    fun preview(letter: Char): List<String> =
        defaults[letter]?.take(3)?.map { it.toString() }.orEmpty()

    /** A partial or unavailable ranking must not shrink the already visible cold-start list. */
    fun refine(current: List<String>, ranked: List<String>): List<String> {
        if (ranked.isEmpty()) return current
        return (current.take(2) + ranked + current).distinct().take(6)
    }

    fun fill(letter: Char, texts: Array<String>, indices: IntArray, base: Int,
             hidden: (String) -> Boolean): Pair<Array<String>, IntArray> {
        val fallback = defaults[letter]
        if (fallback == null) {
            // i/u/v can start special modes. Never invent a Chinese reading for a bare key.
            val literals = listOfNotNull(letter.toString(), letter.uppercase(),
                "ü".takeIf { letter == 'v' }).filterNot(hidden)
            return literals.toTypedArray() to IntArray(literals.size) { base - it }
        }
        val head = linkedMapOf<String, Int>()
        val tail = linkedMapOf<String, Int>()
        val semantic = EmojiSuggestions.forInput(letter.toString(), null)
        for (i in texts.indices) {
            val text = texts[i]
            if (HiddenCandidateRules.isFaceSuggestion(text) && (text != semantic || hidden(text))) continue
            val target = if (text.any { it in '㐀'..'鿿' }) head else tail
            target.putIfAbsent(text, indices[i])
        }
        if (head.size < 8) {
            for ((i, ch) in fallback.withIndex()) {
                val word = ch.toString()
                if (!hidden(word)) head.putIfAbsent(word, base - i)
                if (head.size >= 8) break
            }
        }
        head.putAll(tail)
        return head.keys.toTypedArray() to head.values.toIntArray()
    }
}
