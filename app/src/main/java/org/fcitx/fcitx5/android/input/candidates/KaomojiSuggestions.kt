// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Text faces keyed to complete everyday phrases. Nine-key matches also require a matching word. */
internal object KaomojiSuggestions {
    const val INDEX = -112_000

    private data class Meaning(val face: String, val spellings: Set<String>, val words: Set<String>)

    private val meanings = listOf(
        Meaning("(^_^)", setOf("kaixin", "gaoxing", "weixiao"), setOf("开心", "開心", "高兴", "高興", "微笑")),
        Meaning("(≧▽≦)", setOf("haha", "hahaha", "haoxiao"), setOf("哈哈", "哈哈哈", "好笑")),
        Meaning("(・∀・)ﾉ", setOf("nihao", "zaoan", "dazhaohu"), setOf("你好", "早安", "打招呼")),
        Meaning("( ´ ▽ \u0060 )ﾉ", setOf("zaijian", "baibai", "wanan"), setOf("再见", "再見", "拜拜", "晚安")),
        Meaning("(•̀ᴗ•́)و", setOf("jiayou", "zhichi", "guli"), setOf("加油", "支持", "鼓励", "鼓勵")),
        Meaning("(｡•̀ᴗ-)✧", setOf("henbang", "taibang", "feichangbang"), setOf("很棒", "太棒", "非常棒")),
        Meaning("(•‿•)", setOf("xiexie", "ganxie"), setOf("谢谢", "謝謝", "感谢", "感謝")),
        Meaning("(づ｡◕‿‿◕｡)づ", setOf("baobao", "yongbao"), setOf("抱抱", "拥抱", "擁抱")),
        Meaning("(╥﹏╥)", setOf("nanguo", "weiqu", "haoshangxin"), setOf("难过", "難過", "委屈", "好伤心", "好傷心")),
        Meaning("(⁄ ⁄•⁄ω⁄•⁄ ⁄)", setOf("haixiu", "lianhong"), setOf("害羞", "脸红", "臉紅")),
        Meaning("(⊙_⊙)", setOf("jingya", "chijing", "zhenjing"), setOf("惊讶", "驚訝", "吃惊", "吃驚", "震惊", "震驚")),
        Meaning("¯\\_(ツ)_/¯", setOf("wunai", "wuyu"), setOf("无奈", "無奈", "无语", "無語")),
        Meaning("(>_<)", setOf("haofan", "tengtong"), setOf("好烦", "好煩", "疼痛")),
        Meaning("(๑´ڡ\u0060๑)", setOf("haochi", "zhenhaochi"), setOf("好吃", "真好吃")),
    )
    private val byLetters = meanings.flatMap { group -> group.spellings.map { it to group } }.toMap()
    private val byDigits = byLetters.entries.groupBy(
        keySelector = { NineKeyCandidateRules.encodeDigits(it.key) },
        valueTransform = { it.value },
    )

    private val faces = meanings.mapTo(hashSetOf()) { it.face }
    fun isFace(text: String) = text in faces

    fun match(pinyin: String, digits: String?, ranked: Array<String>): String? {
        if (digits != null) {
            val leading = ranked.take(6).toSet()
            return byDigits[digits]?.firstOrNull { group -> group.words.any(leading::contains) }?.face
        }
        val code = pinyin.trim().lowercase()
        if (code.isEmpty() || code.any { it !in 'a'..'z' && it != '\'' && it != ' ' }) return null
        return byLetters[code.filter { it in 'a'..'z' }]?.face
    }

    fun place(texts: Array<String>, indices: IntArray, face: String): Pair<Array<String>, IntArray> {
        if (texts.size != indices.size) return texts to indices
        val entries = texts.zip(indices.toTypedArray()).filterNot { it.first == face }.toMutableList()
        var hanWords = 0
        val afterText = entries.indexOfFirst { (text) ->
            text.any { it in '\u3400'..'\u9fff' } && ++hanWords == 2
        }
        if (afterText < 0) return texts to indices
        entries.add(afterText + 1, face to INDEX)
        return entries.map { it.first }.toTypedArray() to entries.map { it.second }.toIntArray()
    }
}
