// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/**
 * Reproducible handwriting evaluation set: 100 common, 60 similarly shaped and 40 complex or rare
 * characters. The list is code rather than an asset so the exact revision that produced a baseline
 * is visible in git history; the capture page writes one JSON sample per attempt.
 */
internal object HandwritingEvalSet {
    /** High-frequency characters, disjoint from [similar] and [complex]. */
    val common: List<String> = (
        "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得" +
            "于着下自之年过发后作里用道行所然家种事成方多经么去法学如都同现当没动面起看定天" +
            "分还进好小部其些主样理心她本前开但因只从想实日军者意无力它与长把机十民第公此" +
            "已工使情明性知全三又关点正业外将两高间由问很最重并物手应战向头文体政美相见被" +
            "利什二等产或新制身果加西斯月话合回特代内信表化老给世位次度门任常先海通教儿原" +
            "东声提立及比员解水名真论处走义各入几口认条平系气题活尔更别打女变四神总何电数" +
            "安少报才结反受目太量再感建务做接必场件计管期市直德资命山金指克许统区保至队形" +
            "社便空决治展马科司五基眼书非则听白却界达光放强像难且权思王象完设式色路记南品" +
            "住告类求据程北边死张该交规万取拉格望觉术领共确传师观清今切院让识带导争运笑飞" +
            "风步改收根干造言联持组每济车亲极林服快办议往元英士证近失转夫令准布始怎呢存远"
        ).toList().distinct().take(100).map(Char::toString)

    /** Confusable pairs/groups; the evaluation observes how often the first candidate wins. */
    val similarGroups: List<String> = listOf(
        "未末", "己已巳", "戍戌戊", "拨拔", "辨辩辫", "折拆", "微徽", "蓝篮", "幕慕墓", "燥躁噪",
        "历厉励", "侯候", "即既", "刺剌", "茶荼", "壶壸", "汩汨", "盲肓", "晴睛", "揭竭",
        "峰锋蜂", "籍藉", "摹摩", "涣焕", "慢漫", "亨享", "载栽", "稍捎", "检捡"
    )

    val similar: List<String> = similarGroups.flatMap { it.toList() }
        .map(Char::toString)
        .filterNot { it in common }
        .distinct()
        .take(60)

    /** Structurally dense or infrequent characters that stress the raster recognizer. */
    val complex: List<String> = (
        "龘靐齉爨灪麤彠蠡纛饕餮魑魅魍魉黼黻黋黉黍鼍鼋鼒鼐鼏鼑鬻鬱籲龗龖鱻羴驫骉猋贔屃齾爩"
        ).toList()
        .map(Char::toString)
        .filterNot { it in common || it in similar }
        .distinct()
        .take(40)

    val all: List<String> = common + similar + complex

    init {
        check(common.size == 100) { "common eval set must contain 100 characters" }
        check(similar.size == 60) { "similar eval set must contain 60 characters" }
        check(complex.size == 40) { "complex eval set must contain 40 characters" }
        check(all.size == all.distinct().size) { "eval characters must be unique" }
    }
}
