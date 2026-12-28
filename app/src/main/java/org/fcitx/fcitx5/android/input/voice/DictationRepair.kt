// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Select source text only. Confidence gates come from tools/voice-edit/distill.py. */
internal object DictationRepair {
    private val protected = Regex("原样|照抄|举例|保留|复述|他说|她说|你说过|别改|叫做|读作|打出|输入的是|不删|不要删|怎么写|意思是|这个词|这句话|写的是")
    private val hesitation = Regex("([，,])\\s*(?:呃+|嗯|那个)\\s*[，,]\\s*(?=[\\u4e00-\\u9fff])")
    private val restart = Regex("(我已经|我准备|我打算|我想问|我们需要|你可以|麻烦你|我刚才|我们明天)[，, ]+\\1(?=[\\u4e00-\\u9fff])")
    private val pause = Regex("([啊呀吧呢])呃+(?=是|我|就|先|再|让|要)")
    private val risks = Regex("[没勿别否禁无未非不?？]|取消|或者|还是|如果|假如|是否|可能|应该|要么|换成|不是|也许|暂时|等一下|原来|记得|刚才说")
    private const val separator = "[，,。 ]*(?:啊|哎)?[，, ]*"
    private const val change = "(?:不对|我?说错了|哦不|口误)"
    private const val mark = "$separator$change$separator(?:应该是|改为|是)?"
    private val markers = Regex(change)
    private const val person = "(?:[小老][\\u4e00-\\u9fff]|[\\u4e00-\\u9fff]{1,2}(?:经理|主任|总|老师|师傅|医生|教授|同学|女士|先生|律师))"
    private const val surname = "[赵钱孙李周吴郑王冯陈褚卫蒋沈韩杨朱秦尤许何吕施张孔曹严华金魏陶姜谢邹喻柏水窦章云苏潘葛范彭郎鲁韦昌马苗凤花方俞任袁柳唐罗薛雷贺倪汤殷毕安常乐傅齐康伍余顾孟黄萧尹姚邵汪毛戴宋庞熊纪舒屈项董梁杜阮蓝闵席季贾江郭林钟徐邱高夏蔡田胡程丁邓曾谭刘肖兰于叶段卢麦欧陆樊石鲍龚乔穆郝赖盛易白龙廖史邢洪温文侯黎]"
    private const val shortName = "$surname[\\u4e00-\\u9fff]"
    private val namePair = Regex("^(请|请帮我|麻烦|麻烦你|帮我)?(发给|转给|通知|联系)($shortName)$mark\\2($shortName)([。！]?)$")
    private val recipient = Regex("(发给|通知|联系|转给|安排给)($person)$mark\\1($person)(?=[，,。！ ]|$)")
    private val place = Regex("((?:我|你|他|她|咱)们?(?:跟[小老阿][一-鿿])?(?:去|在|到))([\\u4e00-\\u9fff]{1,9}?)(等我|等你|接你|接我|见面|集合|接人)([啊吧呀]?)$mark\\1([\\u4e00-\\u9fff]{1,12}?)\\3\\4")
    private val alternative = Regex("(送到|改成|订|买)([\\u4e00-\\u9fff]{2,6})$mark\\1([\\u4e00-\\u9fff]{2,6})(?=[，,。！ ]|$)")
    private val context = Regex("^(?:请|麻烦|帮我|我要|我们|我想|请帮我|麻烦你|给我|我|现在|直接|请你|麻烦帮我)?$")
    private val stop = Regex("和|给|再|然后|先|也|把|在|另|等|去|到|才|还|但|能|吗|要|的确|不|没|说|了|过|已经")
    private val month = Regex("([0-9]{1,2})月([0-9]{1,2}[号日])([上下]午[一二三四五六七八九十两0-9]{1,2}点半?)$separator(?:我)?(?:看错|说错|记错)月份了$separator(?:是|改成)([0-9]{1,2})月\\2\\3")
    private val roles = Regex("([小老][\\u4e00-\\u9fff])让([小老][\\u4e00-\\u9fff])([\\u4e00-\\u9fff]{2,8})$separator(?:等一下[，, ]*)?我把人说反了$separator(是?\\2让\\1\\3)(?=[，,。 ]|$)")
    private val amount = Regex("([0-9]{1,6})(份|个|件|张|箱|台|杯|瓶)[，, ]+改成[0-9]{1,6}\\2[，, ]+(?:啊[，, ]*)?我(?:刚)?又数了一下[，, ]+还是\\1\\2(?=[，,。 ]|$)")

    fun disallow(text: String) = protected.containsMatchIn(text)
    fun mayRestart(text: String) = restart.containsMatchIn(text)
    fun smooth(text: String): String {
        var out = text
        if ('，' in text || ',' in text || ' ' in text) {
            if ('嗯' in text || '呃' in text || "那个" in text) out = out.replace(hesitation,"$1")
            out = out.replace(restart,"$1")
        }
        return if ('呃' in text) out.replace(pause,"$1") else out
    }

    // Both the repeated value and its corrected role must be stated by the speaker.
    private val reversal = Regex("^([一-鿿]{1,10})我(付|转|还|借)了([0-9]{1,7}(?:\\.[0-9]{1,2})?元?)[，, ]+(?:哎[，, ]+)?说反了[，, ]+是(你\\2给我\\3)([，,。].*)?$")
    private val objectSwap = Regex("^((?:先|请|麻烦你)?把)([一-鿿]{2,6})((?:发给|交给|转给)$person)[，, ]+哦不[，, ]+我说的是([一-鿿]{2,6})[，, ]+(\\2先别(?:发|交|转)[。！]?)$")
    private val rebook = Regex("^((?:请|帮我|麻烦你)?(?:约到|安排在|改到))((?:下周|周)[一二三四五六日天](?:上午|下午|晚上)[一二三四五六七八九十两0-9]{1,2}点半?)[，, ]*等等[，, ]*(?:下周|周)[一二三四五六日天]也不行[，, ]*还是((?:下周|周)[一二三四五六日天](?:上午|下午|晚上)[一二三四五六七八九十两0-9]{1,2}点半?吧?[。！]?)$")
    // Only accept a speaker-supplied full replacement; never infer a homophone.
    private val spelling = Regex("^((?:请)?(?:收件人写|名字写|姓名填|联系人填|联系人写))([一-鿿]{1,2})([一-鿿])[，, ]+不是[一-鿿]{1,7}的\\3[，, ]+是[一-鿿]{1,7}的([一-鿿])[，, ]+(\\2\\4)([，,。].*)?$")
    private val reviseList = Regex("^把(第[一二三四五六七八九十]+)([张项份条页])和(第[一二三四五六七八九十]+)\\2删掉[，, ]+(?:哎[，, ]+)?(\\3\\2留着[，, ]+删\\1\\2和(第[一二三四五六七八九十]+)\\2吧?[。！]?)$")
    fun explicitCorrection(text: String): String? {
        if (text.length > 120 || disallow(text)) return null
        if ("不是" in text) spelling.matchEntire(text)?.groupValues?.let {
            if (it[3] != it[4] && it[6].none { c -> c in "不别否" }) return it[1]+it[5]+it[6]
        }
        if ("留着" in text) reviseList.matchEntire(text)?.groupValues?.let {
            if (setOf(it[1],it[3],it[5]).size == 3) return it[4]
        }
        if ("说反了" in text) reversal.matchEntire(text)?.groupValues?.let {
            if (!risks.containsMatchIn(it[1])) return it[1]+(if (it[1].endsWith("费") || it[1].endsWith("租") || it[1].endsWith("款")) "是" else "")+it[4]+it[5]
        }
        if ("我说的是" in text) objectSwap.matchEntire(text)?.groupValues?.let {
            if (!risks.containsMatchIn(it[2]+it[4])) return it[1]+it[4]+it[3]+"，"+it[5]
        }
        if ("等等" in text) rebook.matchEntire(text)?.groupValues?.let { return it[1]+it[3] }
        return null
    }

    fun repair(text: String): String {
        if (text.length > 160 || disallow(text)) return text
        if (!markers.containsMatchIn(text)) {
            if (text.any { it in "否别不?？" } || "如果" in text) return text
            month.find(text)?.let {
                val (a, day, _, b) = it.destructured
                val d = day.dropLast(1).toInt()
                if (a.toInt() in 1..12 && b.toInt() in 1..12 && d in 1..28 &&
                    text.take(it.range.first).lastOrNull()?.isDigit() != true)
                    return text.replaceRange(it.range, it.groupValues[4]+"月"+day+it.groupValues[3])
            }
            roles.find(text)?.let {
                if (it.range.first == 0 && !stop.containsMatchIn(it.groupValues[3]))
                    return text.replaceRange(it.range, it.groupValues[4])
            }
            amount.find(text)?.let {
                if (text.take(it.range.first).lastOrNull()?.let { c -> c.isDigit() || c in ".负-" } != true)
                    return text.replaceRange(it.range, it.groupValues[1]+it.groupValues[2])
            }
            return text
        }
        if (markers.findAll(text).take(2).count()!=1 || risks.containsMatchIn(text.replaceFirst(markers,""))) return text
        if (EditConfidence.nameSpan) namePair.matchEntire(text)?.let {
            val parts = it.groupValues
            if (parts[3].last() !in "和与或及再也" && parts[4].last() !in "和与或及再也")
                return parts[1]+parts[2]+parts[4]+parts[5]
        }
        val m = recipient.find(text) ?: place.find(text) ?: alternative.find(text) ?: return text
        val g = m.groupValues
        if (g.size==6) {
            if (!EditConfidence.place || stop.containsMatchIn(g[2]) || stop.containsMatchIn(g[5])) return text
            return text.replaceRange(m.range,g[1]+g[5]+g[3]+g[4])
        }
        if (!context.matches(text.take(m.range.first)) && !text.take(m.range.first).endsWith("，")) return text
        if (g[1] in setOf("送到","改成","订","买")) {
            if (!EditConfidence.repeat || stop.containsMatchIn(g[2]+g[3])) return text
        } else if (!EditConfidence.recipient) return text
        return text.replaceRange(m.range,g[1]+g[3])
    }
}

