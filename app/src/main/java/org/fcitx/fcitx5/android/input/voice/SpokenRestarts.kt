// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** A restart must be followed by the same words and a continuation. Keep
 * quoted speech, quantities, intentional emphasis and independent clauses. */
internal object SpokenRestarts {
    private val protectedText = Regex("个字|这句话|那句话|照读|原样|提到|故意|姓名|书名|叫做|引用|唱|歌词|台词|[“”‘’「」『』]")
    private val repeatedClause = Regex(
        "(^|[，, ])((?:我|我们|你|你们|他|她|他们|她们)(?:现在|目前|可能|打算|觉得|希望|需要|想要|准备|应该|已经|还在|刚刚|认为|考虑|发现|好像)?|如果|因为|所以|但是|然后|虽然|关于|为了|其实)[，, ]{1,3}(?:[呃嗯][，, ]{0,2})?\\2(?!的|们|说)(?=[一-鿿]{2})")
    private val interruptedObject = Regex(
        "((?:把|给|从|跟|向|对|让|请|在|用|拿|将|想要)(?:这|那)(?:个|份|条|项|本|位|件|些|种))[,， ]{1,3}\\1(?=[一-鿿]{2})")
    private val restartedLink = Regex(
        "(^|[，, ])(我觉得|我认为|我想|我们觉得|我们认为|我们想)(其实|就是|还是|个人|目前|现在)\\2(?=[一-鿿]{2})")
    private val nounSubject = Regex(
        "^([一-鿿]{2,7})\\1(?=包括|属于|位于|主要是|主要有|分为|指的是|指的就是|由[一-鿿]{2,8}组成|成立于|诞生于|被称为|起源于)")
    private val shortNoun = Regex("[您它咱我你他她零一二三四五六七八九十百千万亿两没不未无非也再很太最更]|非常|真的|可能|应该|的$|我们|你们|他们|所有|谢谢|喜欢|需要|一定|第|什么|不能|研究|讨论|考虑|学习|问问|商量|练习|尝试|其实|^(.+)\\1$")
    private val brokenWord = Regex(
        "(^|[，, ])(因因为|所所以|但但是|如如果|虽虽然|其其实|然然后|另另外|对对于|关关于|首首先|还还是)")
    private val particle = Regex(
        "(?<=[我你他她它们家就都只的也还又有更比那这])(特特别|非非常|感感觉|发发现|应应该|已已经|可可能|准准备|决决定|打打算|需需要|希希望|以以前|比比较|突突然|可可以|认认为)(?=[一-鿿]{2})")
    private val topicBoundary = Regex("(^|[，, ])(小时候|读书时|上学时|当时|那时候|以前|从前|后来|那段时间|那会儿)的话[，, ]+(?=我|他|她|大家|你)")
    private val duplicatedLink = Regex("(^|[，, ])然后(?=后来|之后又|接着又|接下来又)")

    fun normalize(raw: String): String {
        if (protectedText.containsMatchIn(raw)) return raw
        var s = raw
        if ('，' in s || ',' in s || ' ' in s) {
            s = s.replace(repeatedClause, "$1$2").replace(interruptedObject, "$1")
            if ("的话" in s) s = s.replace(topicBoundary, "$1$2，")
        }
        if ("然后" in s) s = s.replace(duplicatedLink, "$1")
        if ("我" in s) s = s.replace(restartedLink, "$1$2$3")
        val subject = nounSubject.find(s)
        if (subject != null && !shortNoun.containsMatchIn(subject.groupValues[1])) {
            s = s.drop(subject.groupValues[1].length)
        }
        if ((1 until s.length).none { s[it] == s[it - 1] }) return s
        return s.replace(brokenWord) { it.groupValues[1] + it.groupValues[2].drop(1) }
            .replace(particle) { it.value.drop(1) }
    }
}
