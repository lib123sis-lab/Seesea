// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Block standalone insults and unambiguous phrases inside longer suggestions. */
internal object OffensiveWords {
    private val original = setOf(
        "鸡巴", "雞巴", "傻比", "煞笔", "装逼", "装屄", "牛逼", "牛屄", "妈的",
        "草泥马", "去你妈的", "滚你妈的", "贱人", "婊子", "狗屎", "脑残", "裝逼", "你媽的",
        "他媽的", "媽的", "操你媽", "去你媽的", "賤人", "腦殘"
    )
    // Only high-confidence constructions may match inside a longer Chinese candidate.
    private val phrases = setOf(
        "傻屌", "傻叼", "傻吊", "煞屌", "傻毙", "傻叉", "傻缺", "傻狗", "傻批",
        "傻杯玩意", "大傻b", "你个傻b", "是个傻b", "蠢逼", "蠢货", "蠢猪", "蠢驴", "脑残粉",
        "脑残货", "脑子有屎", "脑子被驴踢了", "你个智障", "你个白痴", "死废物", "废物一个", "臭不要脸", "不要脸的东西",
        "臭傻子", "狗屁不通", "狗屁玩意", "狗逼", "狗屌", "狗东西", "狗日你", "狗娘养", "狗杂碎",
        "杂碎东西", "小杂种", "死畜生", "人渣败类", "你个垃圾", "滚你丫", "滚远点", "给我滚蛋", "给老子滚",
        "有多远滚多远", "快去死", "赶紧去死", "你怎么不去死", "你咋不去死", "去死好了", "你妈炸了", "去你大爷", "去你娘",
        "操你全家", "艹你全家", "草你全家", "操你老母", "干你老母", "操你祖宗", "草你大爷", "艹你大爷", "日你大爷",
        "日你妈", "日你娘", "日你全家", "操尼玛", "草尼玛", "艹尼玛", "去尼玛", "妈了个巴", "他娘的",
        "你娘的", "臭婊", "死婊", "绿茶婊", "臭贱人", "小贱人", "死贱货", "臭娘们",
        "死肥猪", "丑八怪", "你个混蛋", "混账东西", "鳖孙子", "龟儿子", "龟孙子", "王八羔子", "屌你老母",
        "丢你老母", "丢雷老母", "顶你个肺", "死扑街", "冚家产", "冚家富贵", "你个扑街", "食屎啦", "食屎狗",
        "死八婆", "妈了个屌", "屌毛玩意", "死变态", "臭流氓", "强奸你", "干死你", "弄死你个", "打死你个",
        "去吃屎", "吃屎吧", "别鸡巴", "別雞巴", "傻逼", "傻屄", "傻哔", "傻嗶", "臭傻逼",
        "大傻比", "操你妈", "操你大爷", "操他妈", "草你妈", "艹你妈", "曹你妈", "肏你妈", "干你娘",
        "幹你娘", "干你妈", "幹你妈", "操你娘", "日你先人", "去你妈", "滚你妈", "他妈的", "你妈的",
        "妈了个逼", "妈了个巴子", "妈卖批", "妈卖皮", "狗日的", "死全家", "全家死光", "狗杂种", "狗娘养的",
        "狗崽子", "狗比玩意", "臭婊子", "死贱人", "贱货", "贱种", "王八蛋", "小瘪三", "没屁眼",
        "脑残玩意", "脑子进屎", "吃屎去", "滚犊子", "去死吧", "废物东西", "扑街仔", "冚家铲"
    )
    // These can match whole tokens in mixed-language phrases, never a substring of a name.
    private val profanity = setOf(
        "fuck", "fucks", "fucked", "fucker", "fuckers", "fucking", "fuckyou", "fuckoff", "motherfucker",
        "motherfuckers", "motherfucking", "shit", "shitty", "bullshit", "bitch", "bitches", "asshole", "assholes",
        "arsehole", "bastard", "bastards", "dickhead", "shithead", "cocksucker", "dumbass", "jackass", "prickhead",
        "cunt", "wanker", "fuckface", "douchebag", "nmsl", "cnmb", "wcnm", "ntmd", "mdzz",
        "tnnd", "qnmd", "qnmdb", "cnmgb", "wqnmlgb", "nmlgb", "wcnmd"
    )
    val entries = original + phrases + profanity + setOf(
        "他奶奶的",
        "傻蛋", "傻帽", "傻冒", "傻卵", "傻篮子", "煞比", "煞b", "傻x", "傻币",
        "二屌", "二百五", "二傻子", "憨批", "憨逼", "憨货", "蠢蛋", "蠢材", "蠢狗",
        "脑残儿", "脑子有病", "没长脑子", "狗比", "狗b", "臭狗屎", "屌毛", "吊毛", "屌人",
        "屌爆了", "屌样", "屌你妈", "屌你老味", "装屌", "装傻逼", "死垃圾", "死胖子", "死八公",
        "死三八", "丑逼", "死蠢", "大蠢货", "老不死", "没教养的东西", "畜牲不如", "小畜生", "杂碎",
        "烂人", "烂东西", "贱逼", "贱b", "卧操", "我肏", "我日", "我尼玛", "艹尼马",
        "我他妈", "特么", "特喵的", "玛的", "麻痹的", "你麻痹", "马勒戈壁", "马勒个逼", "妈个逼",
        "妈的巴子", "你妈逼", "你他妈", "你特么", "尼玛的", "妈卖批的", "操蛋", "艹蛋", "狗屁话",
        "放你妈的屁", "冚家剷", "痴线佬", "黐线佬", "戆鸠", "含家铲", "仆街仔", "扑你个街", "死仔包",
        "啥逼", "傻壁", "煞笔玩意", "傻波一", "大傻叉", "大傻狗", "大傻批", "傻13", "傻13玩意",
        "傻bi", "傻diao", "shabi", "shǎbī", "sha逼", "sha屌", "nmsle", "nmslese", "tmds",
        "ntm", "nmb", "cnmd", "qnmb", "mabi的", "cao你妈", "fck", "fuk", "fk you",
        "fkyou", "wtf", "stfu", "gtfo", "b1tch", "sh1t", "f**k", "傻b", "煞逼",
        "傻雕", "傻鸟", "智障玩意", "白痴", "二逼", "二货", "逗逼", "逗比", "牛b",
        "装b", "装比", "装批", "牛批", "苦逼", "撕逼", "逼养的", "鸡吧", "屌丝",
        "屌你", "你大爷的", "你丫的", "你妹的", "卧槽", "我靠", "我操", "我艹", "我草",
        "卧艹", "特么的", "尼玛", "妈蛋", "玛德", "妈逼", "死鬼佬", "滚蛋", "滚你丫的",
        "混账", "混蛋", "畜生", "畜牲", "杂种", "狗屁", "狗贼", "狗腿子", "人渣",
        "鳖孙", "臭三八", "烂货", "垃圾玩意", "扑街", "仆街", "痴线", "黐线", "戆居",
        "sb", "cnm", "tmd", "mmp", "妈个巴子", "他喵的", "你丫闭嘴"
    )
    private val byFirst = phrases.map(::normalize).distinct().groupBy { it.first() }
    private const val traditional = "媽雞裝賤腦殘爺滾雜種東養貨孫龜賣沒廢撲鏟豬驢鳥絲瑪賬賊鱉們變態爛線癡丟頂個嗶別幹斃臉遠趕緊戶衝綠醜帳產貴強姦殺樣兒籃幣鷄鳩長藍髒癟剷"
    private const val simplified =  "妈鸡装贱脑残爷滚杂种东养货孙龟卖没废扑铲猪驴鸟丝玛账贼鳖们变态烂线痴丢顶个哔别干毙脸远赶紧户冲绿丑账产贵强奸杀样儿篮币鸡鸠长蓝脏瘪铲"
    private fun normalize(word: String): String {
        var out: StringBuilder? = null
        for (i in word.indices) {
            val c = word[i]
            val mapped = when (c) {
                in 'A'..'Z' -> c.lowercaseChar()
                in '０'..'９' -> c - 0xfee0
                in 'Ａ'..'Ｚ', in 'ａ'..'ｚ' -> (c - 0xfee0).lowercaseChar()
                '～', '~', '…', '？', '?', '：', ':', '．', '／', '＿', '－', '—', '|', '｜',
                '⁠', '­', '·', '•', '*', '＊', '-', '_', '/', '.', '。', '！', '!', '，', ',', '、',
                '\u200B', '\u200C', '\u200D', '\uFEFF' -> null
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
        if (value === word && word[0] in 'a'..'z' && word.all { it in 'a'..'z' }) return false
        var hasLatin = false
        for (i in value.indices) {
            if (value[i] in 'a'..'z') hasLatin = true
            else if (byFirst[value[i]]?.any { value.startsWith(it, i) } == true) return true
        }
        if (!hasLatin) return false
        // Retain word boundaries before stripping separators, so "class" and "USB" stay intact.
        var start = -1
        for (i in 0..word.length) {
            val c = word.getOrNull(i)
            if (c != null && (c in 'a'..'z' || c in 'A'..'Z' || c in 'Ａ'..'Ｚ' || c in 'ａ'..'ｚ' ||
                    c in '0'..'9' || c in '０'..'９')) {
                if (start < 0) start = i
            } else if (start >= 0) {
                if (i - start >= 4 && normalize(word.substring(start, i)) in profanity) return true
                start = -1
            }
        }
        return false
    }
}
