// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Repairs in the unpunctuated ASR stream. A restart is accepted only when the
 * repeated verb, role or unit identifies both ends of the replacement. */
internal object OralSegments {
    private val quoted = Regex("[“”‘’「」『』\"@<>]|原文|照着念|不要改|怎么写|逐字|原话|口头禅|读作|语气词|照抄|举例|例如|假设|听说|复述|网址|https?://|www\\.")
    private val hesitant = Regex("可能|或者|大约|大概|也许|我想想|是吗|算了|是否|估计|要不|还没|未必|说不定|不一定|[?？]|别发|别去|不要|并非|不是|没说|没让|错了吗|还不确定")
    private val disfluent = Regex("呃|嗯|就是就是|然后，然后|我我|他他|她她|你你|先把先把|我在我在|这份这份|那份那份|这个这个|已经已经|麻烦麻烦|还是还是|去去|来来")
    private val pauses = listOf(
        // Keep a demonstrative when it modifies a noun. Require either an
        // isolated pause, a calendar word or a subject followed by a predicate.
        Regex("^(?:嗯+|呃+)那个(?:[，, ]+(?=[一-鿿]{3})|(?=(?:(?:下|这|本)?周[一二三四五六日天]|[一-鿿]{2,3}(?:说|问|预计|只能|还没|没有|暂时|已经|打算|准备))))") to "",
        Regex("([一-鿿]{1,6})[，, ]+(?:呃+|嗯+)[，, ]+\\1(?=[一-鿿])") to "$1",
        Regex("([，, ])(?:就是(?:说)?){2}[，, ]+(?=[一-鿿])") to "$1",
        Regex("^(然后|所以|但是|可是)[，, ]+\\1(?=[一-鿿])") to "$1",
        Regex("^(我|你|她|他)\\1(?=把|将|来|去|昨天|刚才|刚刚|上次|上周)") to "$1",
        Regex("^(?:嗯+|呃+)(?:那个|就是)?[，, ]*(?=我|请|麻烦|能不能|可以|今天|明天|后天|我们|你|他|她|希望|大家)") to "",
        Regex("(能不能|能否|可不可以|麻烦|请问|想问一下|先把|要是|如果|希望|打算|我刚才)(?:就是)?(?:嗯+|呃+)(?:就是)?(?=[一-鿿])") to "$1",
        Regex("(?:嗯+|呃+)(?:就是|那个)(?=[0-9０-９])") to "",
        // A pause inside a noun phrase does not turn the demonstrative
        // into a filler. Leave lexical interjections and quoted sounds alone.
        Regex("([那这]个)(?:呃+|嗯+)(?![嗯哼哈逆])(?=[一-鿿]{2,})") to "$1",
        Regex("(我|他|她|你)\\1(?=想|真的|要|能|准备|已经|还没|明天|昨天|觉得|可以|不想|打算|现在)") to "$1",
        Regex("(这份|那份|这个|先把|我在|已经|还是)\\1(?=[一-鿿])") to "$1",
        Regex("麻烦麻烦(?=你|您|大家)") to "麻烦",
        Regex("(准备|打算)\\1(去|来)\\2(?=[一-鿿])") to "$1$2"
    )
    private const val marker = "[，, ]*(?:哦|哎|嗯|呃)?(?:不对|说错了|口误|更正一下)[，, ]*(?:应该是|改为|改成|是)?"
    private const val noun = "[一-鿿]{2,9}"
    private const val quantity = "(?:[零〇一二三四五六七八九十百千万两]{1,9}|[0-9]{1,8}(?:[.][0-9]{1,3})?)"
    private const val unit = "(?:公斤|千克|小时|分钟|箱|盒|个|份|张|本|台|米|套|人|件|杯|袋|桶|元|块钱|万元|美元|根|包|批|辆)"
    private val sameRole = listOf(
        Regex("(发给|交给|转给|通知|联系|送到|送往|寄给|交由|抄送给|寄到)($noun)$marker\\1($noun)([。！]?)$"),
        Regex("(请|让|由|在|从)($noun)(来讲课|来主持|去接站|参加|发言|接车|负责|集合|见面|出发|上课|开会|碰面|等我|办理)$marker\\1($noun)\\3([。！]?)$")
    )
    private val otherRoles = Regex("不|说|问|同时|或者|如果|和|及|也|还要|没有|但是|只是|才|前后|除了|还是|都|再|需要|以及|应该|改成|改到|别|后再")
    private val count = Regex("(印|留|发|要|订|买|带|寄|拿|送|预留|采购|准备|打印)($quantity)($unit)$marker\\1?($quantity)\\3")
    private val onlyCount = Regex("($quantity)($unit)([^，。？！,!?]{1,32})[，, ]*不对[，, ]*只改数量[，, ]*(?:改成|改为|换成)($quantity)\\2([。！]?)$")
    private val finalDay = Regex("(周[一二三四五六日天])改成周[一二三四五六日天]$marker(?:最后)?(?:定|定在|确定为)(周[一二三四五六日天])([。！]?)$")
    private val periodChange = Regex("(上午|下午|早上|晚上|中午)去($noun)$marker\\1改去($noun)([。！]?)$")
    private val moveClock = Regex("(原定|定在|约在|计划)(${quantity}点(?:半)?)(开会|讨论|出发|见面|上课|集合|吃饭|培训)$marker(${quantity}点(?:半)?)((?:[，, ]*(?:地点|时间|地址|其他|其余).*)?|[。！])$")
    private val exact = Regex("^(.*?)[，, ]*(?:等等|等一下)[，, ]*把($noun)(?:换成|改为|改成)($noun)[，, ]*(?:其他|其余)不变[。！]?$")
    private val change = Regex("不对|口误|说错了|更正一下|哦不|最终定|最终确定|最后确定|刚确认了|记错了|纠正一下")
    private val ordinalSeries = Regex("^(.*?(?:三件事|分三项(?:记下来|记录)?|分工如下|待办清单|逐条列出|三点建议|三个步骤|三项任务))[，,：: ]*(?:第一(?:项|条|个|件)?|一是)[，,、 ]*(.{2,64}?)(?:第二(?:项|条|个|件)?|二是)[，,、 ]*(.{2,64}?)(?:第三(?:项|条|个|件)?|三是)[，,、 ]*(.{2,64})$")
    private val later = Regex("第四|四是|第[一二三]|不是|可能|最多|如果|假如|除此之外|先别|不一定|[?？]")
    private fun series(s: String): String? {
        if ("三" !in s || s.length !in 13..220 || ("第一" !in s && "一是" !in s)) return null
        val (title,a,b,c) = ordinalSeries.matchEntire(s)?.destructured ?: return null
        if (title.length>30 || later.containsMatchIn(title) || "不" in title) return null
        val items = listOf(a,b,c).map { it.trim('，','。','；',' ', ',', '、') }
        if (items.any { it.length < 2 || later.containsMatchIn(it) || it[0] in "章节名届排页种次天" }) return null
        return title + "：\n" + items.mapIndexed { i,t -> (i+1).toString()+". "+t }.joinToString("\n")
    }

    private fun restart(s: String): String? {
        if (s.length > 130 || hesitant.containsMatchIn(s)) return null
        if ("不变" in s && ("等等" in s || "等一下" in s)) exact.matchEntire(s)?.let {
            val (line,from,to) = it.destructured
            if (line.indexOf(from) >= 0 && line.indexOf(from) == line.lastIndexOf(from) &&
                !otherRoles.containsMatchIn(from+to) && to !in line) return line.replaceFirst(from,to)
        }
        val match = change.find(s) ?: return null
        if (match.next()!=null || "不" in s.take(match.range.first) || "说" in s.take(match.range.first).replace("说明","")) return null
        for ((index,pattern) in sameRole.withIndex()) {
            val m = pattern.find(s) ?: continue
            val old = m.groupValues[2]
            val new = m.groupValues[3+index]
            if (otherRoles.containsMatchIn(old+new)) return null
            val role = if (index==0) "" else m.groupValues[3]
            return s.take(m.range.first) + m.groupValues[1] + new + role + m.groupValues.last()
        }
        onlyCount.find(s)?.let {
            val (amount,unit,tail,value,stop) = it.destructured
            if (Regex("[0-9零一二三四五六七八九十百千万两负点.，+-]$").containsMatchIn(s.take(it.range.first)) ||
                Regex("[0-9零一二三四五六七八九十百千万两]+$unit").containsMatchIn(tail)) return null
            if (amount != value) return s.take(it.range.first) + value + unit + tail + stop
        }
        count.find(s)?.let {
            val (action,_,measure,value) = it.destructured
            val suffix = s.drop(it.range.last+1)
            if (suffix.startsWith("万") || suffix.startsWith("十") || suffix.startsWith("百") || change.containsMatchIn(suffix)) return null
            return s.take(it.range.first) + action + value + measure + suffix
        }
        finalDay.find(s)?.let { return s.take(it.range.first)+it.groupValues[2]+it.groupValues[3] }
        periodChange.find(s)?.let {
            val (period,from,to,stop) = it.destructured
            if (!otherRoles.containsMatchIn(from+to)) return s.take(it.range.first)+period+"去"+to+stop
        }
        moveClock.find(s)?.let {
            val (verb,_,what,time,tail) = it.destructured
            if (DictationSpans.validReplacement(time)) return s.take(it.range.first)+verb+time+what+tail
        }
        return null
    }

    // Only move complete clauses with explicit grammatical links. Keep the
    // original modality, attribution and relative order inside the moved slots.
    private val links = Regex("要是|如果|这事|这个事|这件事|我就是觉得|还不好说|我说的是|我是听|我才|我觉得|没来得及|的话|这么个情况|我个人而言|这个问题|这块儿|总体来讲|从我的角度|我是说|我的意思是|我想说的|来不及|我跟|我就是想|我的想法|只不过|就是说|我建议|最好|之所以|总的来说|其实吧|说白了")
    private val unsafeMove = Regex("不对|除非|否则|其实是|我没说|我没有说|我不觉得|有人说|反过来|是不是|[？?！!；;：:\n]")
    private const val slot = "([一-鿿A-Za-z0-9]{2,24}?)"
    private const val pause = "[，, ]*"
    private const val calendar = "(?:今天|明天|后天|大后天|上午|下午|晚上|(?:上|下|本|这)?周末|(?:上|下|本|这)?(?:周|星期|礼拜)[一二三四五六日天]|[一-鿿]{2,5}当天|[0-9一二三四五六七八九十]{1,3}月[0-9一二三四五六七八九十]{1,3}[日号])"
    private val structure = listOf(
        Regex("^(?:其实吧|说白了|怎么说呢|总的来说)?${pause}(?:我的想法是|我是觉得|我想说的就是|我就是想说|我的意思是)${pause}(?:就是)?${pause}(咱们|我们|大家)(可以)?先${slot}${pause}(?:然后|之后|完了以后)${pause}(?:再|咱们再|我们再)${slot}$") to
            "我的想法是，$1$2先$3，再$4",
        Regex("^没(交|发|寄|提交|上交)的(?:那个|那份)?(?:就是|是)${slot}(?:这份|这个)${pause}${slot}已经(写|做|整理|准备)完了${pause}只是没来得及\\1$") to
            "$3已经$4完了$2，只是没来得及$1",
        Regex("^($calendar|这周)(交|提交|发|寄)(?:这个|这份)?${slot}[啊呀]?${pause}只有${slot}(同意|批准|签字|确认)了${pause}我才\\2$") to
            "只有$4$5，我才会在$1$2$3",
        Regex("^${slot}比${slot}${pause}我觉得更(着急|紧急|重要|合适|必要|麻烦)的还是(?:前面那个|前者)$") to
            "我觉得$1比$2更$3",
        Regex("^我跟${slot}说的意思(?:吧|呢)?${pause}是如果${slot}(忙|没空|不方便)${pause}就(别|不要)${slot}$") to
            "如果$2$3，就$4$5，这是我跟$1说的意思",
        Regex("^($calendar)别去了${pause}${slot}${pause}我是说那边(修路|施工|停电|下雨|装修)呢$") to
            "$2那边正在$3，$1就别去了",
        Regex("^(?:其实吧|怎么说呢|说白了)${pause}(?:就是)?我(?:个人)?觉得(?:吧|呢)?${pause}${slot}${pause}(?:主要是因为|主要就是因为|是因为)${slot}$") to
            "因为$2，所以我认为$1",
        Regex("^${slot}${pause}我想说的(?:呢|吧)?(?:就是|是)${pause}先${slot}${pause}然后再${slot}$") to
            "$1，我的意思是先$2，再$3",
        Regex("^$slot(?:这个事|这件事|这事儿?)吧$pause(我觉得|我认为)$pause(先别急着|暂时不要)(定|改|提交|发布|发出)${pause}因为$slot$") to
            "因为$5，$2$3$4$1",
        Regex("^(?:等一等|再等一等|先等等|再等等)吧$pause${slot}的事$pause(?:要是|如果)${slot}的话$") to
            "如果$2，$1的事就再等等吧",
        Regex("^我不反对这个$slot${pause}我就是觉得吧$pause(得|应该|需要)$slot$") to
            "我觉得还$2$3，但我并不反对$1",
        Regex("^$slot${pause}(?:这事儿?|这件事)吧${pause}我是听([一-鿿]{2,6})说的$") to
            "我听$2说，$1",
        Regex("^别急着(联系|通知|回复|催促|打扰)$slot${pause}我说的是等$slot(确认|同意|签字|批准)了再\\1$") to
            "等$3$4后再$1$2，先别着急",
        Regex("^$slot(做不做|去不去|买不买|办不办)还不好说呢?${pause}要看${slot}能不能$slot$") to
            "$1$2还不确定，要看$3能否$4",
        Regex("^(?:那个)?${slot}的事${pause}你帮我(问问|问一下)$slot$pause(?:要是|如果)方便的话$") to
            "如果方便，关于$1的事，请帮我$2$3",
        Regex("^我这边是这么个情况${pause}(?:就是|就是说)${pause}(?!他|她|对方|客户|大家|他们|我们|同事|今天|明天|现在)(?:我)?(暂时|刚才|一直|已经|还|刚刚|目前)${slot}$") to
            "我$1$2",
        Regex("^要是${slot}(?:那会儿|的时候)${slot}的话${pause}(我|我们|大家|咱们|你|你们)就${slot}$") to
            "如果$1时$2，$3就$4",
        Regex("^(?:从我的角度来看|就我个人而言|总体来讲|总的来说)${pause}我(?:个人)?(?:是)?(?:觉得|认为)${pause}${slot}$") to
            "我认为$1",
        Regex("^(?:我觉得|我认为)${pause}(?:这个问题|这件事)(?:吧|儿)?${pause}(?:最主要的原因就是|主要是因为|主要原因就是)${slot}$") to
            "我认为，主要原因是$1",
        Regex("^(?:我觉得|我想)${pause}(?:如果|要是)${slot}的话${pause}(我们|大家|咱们|我|你|你们)(?:还是|就)(最好|应该|可以|得|需要)${slot}$") to
            "我认为，如果$1，$2$3$4",
        Regex("^${slot}(?:这个事儿?|这个问题|这件事)(?:吧|呢)${pause}你直接(?:上|去)${slot}(?:去)?(问|办|查|领|取|登记)(?:一下)?就(?:成|行|可以)了?$") to
            "关于$1，直接去$2$3就行",
        Regex("^${slot}这块儿呢${pause}(?:说白了|简单来说)(?:得|需要)(我们|咱们|你们|他们)自己掏腰包$") to
            "$1需要$2自己承担",
        Regex("^没(交|发|寄|送|报)的那个(?:就)?是${slot}${pause}这份${slot}已经(写完|做完|整理好|准备好)了${pause}只是没来得及\\1$") to
            "$3已经$4了$2，只是没来得及$1",
        Regex("^((?:下|这|本)?周[一二三四五六日天]|今天|明天|后天)(交|发|寄|报|送|提交|发送|寄出)这(?:份|个|本|封)${slot}[啊呀吧]${pause}只有${slot}(同意|批准|签字|确认)了${pause}我才\\2$") to
            "只有$4$5，我才会在$1$2$3"
    )
    private fun reorder(raw: String): String? {
        if (raw.length !in 12..96 || !links.containsMatchIn(raw) || unsafeMove.containsMatchIn(raw)) return null
        val line = raw.removeSuffix("。")
        for ((rule,format) in structure) {
            val match = rule.matchEntire(line) ?: continue
            if (match.groupValues.drop(1).any { "但是" in it || "如果" in it || "要是" in it || "或者" in it }) return null
            return rule.replaceFirst(line,format).replace("更着急", "更急") + if (raw.endsWith('。')) "。" else ""
        }
        return null
    }

    fun edit(raw: String, punctuation: Boolean): String? {
        if (quoted.containsMatchIn(raw)) return null
        if (punctuation) {
            series(raw)?.let { return it }
            reorder(raw)?.let { return it }
        }
        if ("第一" in raw || "第二" in raw || "想问" in raw || "请问" in raw) return null
        if (change.containsMatchIn(raw) || "不变" in raw || "改成" in raw || "最后定" in raw)
            return SpokenRepairs.resolve(raw) ?: restart(raw)
        if (!disfluent.containsMatchIn(raw)) return null
        var s=raw
        for ((re,sub) in pauses) s=re.replace(s,sub)
        return s.takeIf { it != raw && it.isNotBlank() }
    }
}
