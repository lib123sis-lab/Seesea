// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Join explicitly related clauses. No clause may be dropped or reordered
 * past a quotation, correction, alternative, or a change of subject. */
internal object SpokenClauses {
    private const val part = "[^，,。；;！？!?：:\\n]{2,48}"
    private const val comma = "[，, ]{1,3}"
    private val reported = Regex("原话|原句|照抄|逐字|听说|据说|转述|复述|举例|例如|比如|说过|表示|问我|对话|[；;！!：:\\n]")
    private val topic = listOf(
        // The reason is retained as a warning, not a prediction.
        Regex("^((?:这样|这么)(?:一来|的话))${comma}(我|我们)(?:个人)?(?:觉得|认为)(我|我们|大家|咱们)(?:是不是可以|可不可以)(${part})${comma}(?:要不然|不然|否则)(${part})([？?。]?)$") to
            "$1，$2有个想法：$3是否可以$4？否则，$5。",
        Regex("^(我|我们)(现在|目前)?想(?:要)?确认的(?:问题|事情)?(?:呢)?(?:是|就是)${comma}(${part})${comma}(最后|现在)?到底(是谁|是由谁|由谁|谁来|什么时候|有没有|是否)(${part})([？?])$") to
            "$1$2想确认，$3，$4究竟$5$6$7",
        Regex("^(我|我们)其实是希望(你|你们|您|大家)(能|可以)(${part})${comma}(?:不用|不必)现在${comma}(${part}?)(?:就行|就可以)(。?)$") to
            "$1其实希望$2$3$4，不必现在，$5即可$6",
        Regex("^(这样|这么)吧[，, ]*(我|我们|大家|咱们)(还是|可能|恐怕)?(?:得|需要)把(${part}?)(先)?(做完|核实|确认|交上去|提交|处理好|办完|解决|弄清楚)${comma}(剩下的|其他的|其余的)(再${part})(。?)$") to
            "$1吧，$2$3需要$5把$4$6，$7$8$9"
    )

    // The first clause supplies a relation; the remaining slots are copied in
    // source order. A hesitation is never a reason to invent a causal link.
    private const val gap = "[，, ]{0,3}"
    private val context = Regex("^(?:我|事情|情况|现在|目前|还有|另外|如果|要是)")
    private val literalSpeech = Regex("原样|改成|不对|说的话|听.{1,8}的话|相信.{1,8}的话|转达.{1,8}的话|[“”‘’「」『』]")
    private val outline = listOf(
        Regex("^(?:事情|情况)(?:呢|啊)?${gap}(?:是这样(?:子)?的|是这么回事(?:儿)?)[，, ]+(我|我们|对方|客户|他们)(${part})${comma}(所以|但是|可是|不过|因此|而且)(?:呢)?${gap}(${part})(。?)$") to
            "$1$2，$3$4$5",
        Regex("^(我|我们)(现在|目前)?(?:的)?(想法|意见)(?:呢|吧)?${gap}(?:就是说|就是|是)${gap}一方面(?:呢)?${gap}(${part}?)${gap}(?:然后)?另一方面(?:呢)?${gap}(${part})(。?)$") to
            "$1$2的$3是，一方面$4，另一方面$5$6",
        Regex("^(我|我们)(现在|目前)?(主要)?想(?:跟|向)(你|您|你们|大家)(再)?确认(?:一下)?的(?:问题|事情)?(?:呢)?${gap}(?:就是|是)${gap}(${part}?)(能不能|可不可以|有没有|是不是|会不会)(${part})([。？?]?)$") to
            "$1$2$3想向$4$5确认，$6$7$8$9",
        Regex("^(?:还有|另外还有)(?:一个|一件)(?:事儿|事情|事)(?:呢|啊)?${gap}(?:就是说[，, ]+|(?:就是|是)${gap})(我|我们|请|希望|麻烦)(${part})${comma}(因为|所以|不然|否则|但是|如果|要是|最好)(${part})([。？?]?)$") to
            "另外，$1$2，$3$4$5",
        Regex("^(?:如果|要是)(${part}?)(?<!的|那|说|讲|他|她|你|我|您|们|听|一句|原)的话(?:呢)?${gap}(我|我们|咱们|大家|你|你们|您)(就|也|还是|可能|最好|可以|应该)(${part}?)${gap}(?:要不然|不然|否则)(?![的话])(${part})(。?)$") to
            "如果$1，$2$3$4，否则，$5$6",
        Regex("^(我|我们)(现在|目前)?(?:有个|有一个)(?:顾虑|担心)(?:呢|吧)?${gap}(?:就是|是)${gap}(?:如果|要是)(${part}?)(?<!的|那|说|讲|他|她|你|我|您|们|听|一句|原)的话${gap}(我|我们|他|她|客户|对方|大家|就|可能|会)(${part})(。?)$") to
            "$1$2担心，如果$3，$4$5$6",
        Regex("^(现在|目前)(?:的)?(情况|问题)(?:呢)?${gap}(?:就是说[，, ]+|(?:就是|是)${gap})(${part})${comma}(?:所以呢|所以|因此)${gap}(${part})(。?)$") to
            "$1的$2是$3，因此，$4$5"
    )
    private val plan = Regex("^((?:今天|明天|这次|接下来)?(?:我|我们)?(?:就)?(?:说|讲|安排|交代|说明))(三件事|三点|三项任务)${comma}首先呢?(${part})${comma}(?:然后|其次|接着)呢?(${part})${comma}最后呢?(${part})(。?)$")
    private val doubt = Regex("如果|要是|否则|可能|大概|未必|比如|假设|或者|还是|只是|不一定|最多|第一|第二|第三|第四")
    private val causal = Regex("^(我|我们)(现在|目前)(?:主要是|主要)卡在(${part}?)这个环节了?${comma}(?:所以呢?|因此)[，, ]*((?:后面|后续|接下来)?${part}?)(也|还|暂时|也暂时)?(?:没办法|没有办法)(确定|安排|确认|计算|完成|落实|处理|核实)(。?)$")

    // Only collapse a restart with syntactic evidence on both sides.
    // Do not normalize ordinary reduplication, quantifiers or emphatic adjectives.
    private val restart = listOf(
        Regex("(^|[，, ])(这|那)\\2(?=个|份|位|条|种|件|次|本|张|些|时候)") to "$1$2",
        Regex("(^|[，, ])(我|你|她|他|它)\\2(?=们|的|以前|当时|可能|感觉|决定|打算|认为|觉得|想|应该|正好)") to "$1$2",
        Regex("(^|[，, ])(因为|所以|然后|但是|如果|我们|他们|大家|虽然|而且|关于|为了|由于|其实)\\2(?=[一-鿿]{2})") to "$1$2",
        Regex("(这个|那个)\\1\\1(?=[一-鿿]{2})") to "$1",
        Regex("(^|[，, ])(我|你|他|她)\\2{1,2}(?=那时|那会|是|有|已经|正在|准备|那天|当时|以前|后来|刚才)") to "$1$2",
        Regex("(^|[，, ])(有时候|当时|那时候|这时候|那会儿|刚才|现在|最近)\\2(?=我|你|他|她|我们|大家)") to "$1$2",
        Regex("(想|希望|需要)(知道|了解|确认|核实|查明|弄清楚)\\1\\2(?=我|你|他|她|您|这个|那个|这件|那件|什么|多少|哪里|谁)") to "$1$2",
        Regex("([我你他她])在在(?=网上|家里|学校|公司|办公室|外面|路上|这里|那里|这边|那边)") to "$1在",
        Regex("([我你他她]们?)有有有(?=过|没有|什么|一个|一些)") to "$1有",
        Regex("([我你他她]们?|大家|[我你他她]俩)就就(?=会|要|能|去|和|把|得|可以|应该|是)") to "$1就",
        Regex("(的|这个|那个|这份|那份)((?:(?![一二三四五六七八九十百千万亿零两没不未无别否很太最再更])[一-鿿]){2,4})\\2(?=已经|还没|特别|比较|需要|出了|坏了|丢了|过期了)") to "$1$2"
    )
    private val intentional = Regex("反复|重复|强调|口吃|发音|叠词|连说|再说一遍|保留|叫作|对话|模仿|[？！?!]")
    private fun hasRestart(s: String): Boolean {
        // Bound the common no-edit case without allocating a list of substrings.
        for (i in 1 until s.length) {
            if (s[i] == s[i-1] || (i >= 2 && s[i] == s[i-2]) ||
                (i >= 3 && s[i] == s[i-3]) || (i >= 4 && s[i] == s[i-4])) return true
        }
        return false
    }

    fun smooth(s: String): String {
        if (s.length !in 7..160 || intentional.containsMatchIn(s) || reported.containsMatchIn(s)) return s
        var result = SpokenRestarts.normalize(s)
        if (!hasRestart(result)) return result
        for ((pattern, replacement) in restart) result = pattern.replace(result, replacement)
        return result
    }

    private val initialPause = Regex("^[嗯呃][，, ]{1,2}(?=我们|我|这样吧|这么吧)")

    private val literal = Regex("(?:写了|写下|念了|说了|读了|输入了|写的|输入的)[一-鿿]{1,8}(?:这|那)?[一二两三四五六七八九十]个字")
    private val recitation = Regex("歌词(?:里|为|是)|诗句(?:里|为|是)|台词(?:里|为|是)|保留.{0,16}[嗯呃]字")
    private val triple = Regex("^([一-鿿]{2,12})\\1\\1[。！!]?$")
    fun preserve(text: String): Boolean {
        if ("的话" in text && literalSpeech.containsMatchIn(text)) return true
        if (recitation.containsMatchIn(text) || text.length <= 37 && triple.matches(text)) return true
        if ("个字" in text && literal.containsMatchIn(text)) return true
        return '三' in text && "首先" in text && "最后" in text &&
            ("三件事" in text || "三项任务" in text || "三点" in text) && doubt.containsMatchIn(text)
    }

    fun rewrite(text: String): String? {
        if (text.length !in 14..152 || (text.none { it in "，, " } && "的话" !in text && "一方面" !in text)) return null
        val raw = if (text[0] in "嗯呃") initialPause.replaceFirst(text, "") else text
        if (reported.containsMatchIn(raw)) return null
        if (context.containsMatchIn(raw) && !literalSpeech.containsMatchIn(raw)) {
            for ((pattern, replacement) in outline) {
                val next = pattern.replaceFirst(raw, replacement)
                if (next != raw) return next
            }
        }
        if (!raw.startsWith("我") && !raw.startsWith("这") && "三" !in raw) return null
        if ('三' in raw && "最后" in raw && !doubt.containsMatchIn(raw)) {
            plan.matchEntire(raw)?.let {
                val (head, count, a, b, c, stop) = it.destructured
                return "$head$count：首先，$a；其次，$b；最后，$c$stop"
            }
        }
        if ("卡在" in raw) causal.matchEntire(raw)?.let {
            val (who, now, step, item, qualifier, action, stop) = it.destructured
            return "$who${now}主要受阻于${step}环节，因此，$item${qualifier}无法$action$stop"
        }
        for ((pattern, value) in topic) {
            val revised = pattern.replaceFirst(raw, value)
            if (revised != raw) return revised
        }
        return null
    }
}
