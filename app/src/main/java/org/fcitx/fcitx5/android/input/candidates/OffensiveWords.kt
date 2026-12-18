// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Block standalone insults and unambiguous phrases inside longer suggestions. */
internal object OffensiveWords {
    private val original = setOf(
        "鸡巴", "雞巴", "傻逼", "傻屄", "傻比", "傻哔", "煞笔", "傻叉", "傻缺",
        "蠢逼", "装逼", "装屄", "牛逼", "牛屄", "你妈的", "他妈的", "妈的",
        "操你妈", "草泥马", "操你大爷", "去你妈的", "滚你妈的", "妈了个逼",
        "狗日的", "王八蛋", "狗杂种", "贱人", "婊子", "狗屎", "脑残", "死全家",
        "傻嗶", "裝逼", "你媽的", "他媽的", "媽的", "操你媽", "去你媽的", "賤人", "腦殘"
    )
    // Only high-confidence constructions may match inside a longer Chinese candidate.
    private val phrases = setOf(
        "别鸡巴", "別雞巴", "傻逼", "傻屄", "傻哔", "傻嗶", "蠢逼", "臭傻逼", "大傻比",
        "操你妈", "操你大爷", "操他妈", "草你妈", "艹你妈", "曹你妈", "肏你妈", "日你妈",
        "干你娘", "幹你娘", "干你妈", "幹你妈", "操你娘", "日你先人", "去你妈", "滚你妈",
        "他妈的", "你妈的", "妈了个逼", "妈了个巴子", "妈卖批", "妈卖皮", "狗日的",
        "死全家", "全家死光", "狗杂种", "狗娘养的", "狗东西", "狗崽子", "狗比玩意",
        "臭婊子", "死贱人", "贱货", "贱种", "王八蛋", "龟孙子", "小瘪三", "没屁眼",
        "脑残玩意", "脑子进屎", "吃屎去", "滚犊子", "去死吧", "废物东西", "扑街仔", "冚家铲"
    )
    val entries = original + phrases + setOf(
        "傻b", "煞逼", "傻批", "傻雕", "傻吊", "傻鸟", "傻狗", "蠢货", "蠢猪", "蠢驴",
        "脑残粉", "脑残货", "智障玩意", "白痴", "二逼", "二货", "逗逼", "逗比",
        "牛b", "装b", "装比", "装批", "牛批", "苦逼", "撕逼", "逼养的", "臭不要脸",
        "鸡吧", "屌丝", "屌你", "屌你老母", "你大爷的", "你丫的", "你妹的",
        "卧槽", "我靠", "我操", "我艹", "我草", "卧艹", "他娘的", "特么的", "尼玛",
        "妈蛋", "玛德", "妈逼", "死鬼佬", "滚蛋", "滚你丫的", "滚远点", "混账", "混蛋",
        "畜生", "畜牲", "杂种", "狗屁", "狗逼", "狗屎", "狗贼", "狗腿子", "狗娘养", "人渣",
        "龟儿子", "鳖孙", "贱逼", "臭三八", "臭娘们", "死变态", "死肥猪", "烂货", "垃圾玩意",
        "扑街", "仆街", "痴线", "黐线", "戆居", "丢你老母", "丢雷老母", "顶你个肺",
        "sb", "nmsl", "cnm", "cnmb", "tmd", "tnnd", "wcnm", "mmp", "mdzz", "ntmd",
        "fuck", "fucking", "fuckyou", "motherfucker", "shit", "bullshit", "bitch", "asshole", "bastard"
    )
    private val byFirst = phrases.groupBy { it.first() }
    private const val traditional = "媽雞裝賤腦殘爺滾雜種東養貨孫龜賣沒廢撲鏟豬驢鳥絲瑪賬賊鱉們變態爛線癡丟頂個嗶別幹"
    private const val simplified =  "妈鸡装贱脑残爷滚杂种东养货孙龟卖没废扑铲猪驴鸟丝玛账贼鳖们变态烂线痴丢顶个哔别干"
    private fun normalize(word: String): String {
        var out: StringBuilder? = null
        for (i in word.indices) {
            val c = word[i]
            val mapped = when (c) {
                in 'A'..'Z' -> c.lowercaseChar()
                in 'Ａ'..'Ｚ', in 'ａ'..'ｚ' -> (c - 0xfee0).lowercaseChar()
                '·', '•', '*', '＊', '-', '_', '/', '.', '。', '！', '!', '，', ',', '、',
                '​', '‌', '‍', '﻿' -> null
                else -> if (c.isWhitespace()) null else traditional.indexOf(c).let { if (it < 0) c else simplified[it] }
            }
            if (mapped != c && out == null) out = StringBuilder(word.length).append(word, 0, i)
            if (mapped != null) out?.append(mapped)
        }
        return out?.toString() ?: word
    }

    fun blocks(word: String, enabled: Boolean): Boolean {
        if (!enabled || word.length < 2) return false
        if (word in entries) return true
        val value = normalize(word)
        if (value !== word && value in entries) return true
        return value.indices.any { i -> byFirst[value[i]]?.any { value.startsWith(it, i) } == true }
    }
}
