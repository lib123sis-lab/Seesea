// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

/**
 * A closed bilingual grammar for brief spoken requests. Each direction parses its own
 * input. Partial matches, free-form names, negation and unknown details stay with Hy-MT.
 * The English is plain text, with no hidden references to the original utterance.
 */
internal object DictationPhrases {
    private class Words(vararg pairs: Pair<String, String>) {
        private val zh = pairs.toMap()
        private val en = pairs.associate { it.second to it.first }
        init {
            require(zh.size == pairs.size && en.size == pairs.size)
        }
        fun pattern(english: Boolean) = (if (english) en else zh).keys
            .sortedByDescending { it.length }.joinToString("|", "(", ")", transform = Regex::escape)
        fun lookup(value: String, english: Boolean) = (if (english) en else zh).getValue(value)
    }

    private val events = Words(
        "会议" to "meeting", "例会" to "regular meeting", "周会" to "weekly meeting",
        "面试" to "interview", "预约" to "appointment", "课程" to "class", "培训" to "training session",
        "聚餐" to "group meal", "讨论" to "discussion", "行程" to "trip", "活动" to "event",
        "考试" to "exam", "电话会议" to "conference call", "视频会议" to "video meeting"
    )
    private val days = mapOf(
        "今天" to "today", "明天" to "tomorrow", "后天" to "the day after tomorrow",
        "周一" to "Monday", "周二" to "Tuesday", "周三" to "Wednesday", "周四" to "Thursday",
        "周五" to "Friday", "周六" to "Saturday", "周日" to "Sunday",
        "下周一" to "next Monday", "下周二" to "next Tuesday", "下周三" to "next Wednesday",
        "下周四" to "next Thursday", "下周五" to "next Friday", "下周六" to "next Saturday", "下周日" to "next Sunday"
    )
    private val periods = mapOf("上午" to "morning", "中午" to "noon", "下午" to "afternoon", "晚上" to "evening", "" to "")
    private val timePhrases = days.flatMap { (day, date) ->
        periods.map { (suffix, period) ->
            day + suffix to when {
                period.isEmpty() -> date
                period == "noon" -> "noon " + (if (day == "后天" || day.startsWith("周")) "on " else "") + date
                day == "今天" -> "this $period"
                day == "后天" -> "the $period of $date"
                else -> "$date $period"
            }
        }
    }
    // “Reschedule for noon” takes a noun phrase. An action happens “at noon”.
    private val time = Words(*timePhrases.toTypedArray())
    private val actionTime = Words(*timePhrases.map { (day, phrase) ->
        day to when {
            day.endsWith("中午") -> "at $phrase"
            day.startsWith("周") || (day.startsWith("后天") && day != "后天") -> "on $phrase"
            else -> phrase
        }
    }.toTypedArray())
    // 中午 can mean a broad interval. English “noon” is already a precise clock time.
    private val beforeClock = Words(*timePhrases.filterNot { it.first.endsWith("中午") }.toTypedArray())
    // Spoken times only. A digit, an unrecognised minute or a time zone must
    // leave the complete request on the model path, without dropping a suffix.
    private val clock = Words(*mapOf(
        "一" to "one", "两" to "two", "三" to "three", "四" to "four",
        "五" to "five", "六" to "six", "七" to "seven", "八" to "eight",
        "九" to "nine", "十" to "ten", "十一" to "eleven", "十二" to "twelve"
    ).flatMap { (zh, en) ->
        listOf("${zh}点" to en, "${zh}点半" to "$en thirty")
    }.toTypedArray())
    private val weather = Words(
        "有点冷" to "a little cold", "很冷" to "very cold", "有点热" to "a little hot", "很热" to "very hot",
        "有点凉" to "a little cool", "风很大" to "very windy", "有点闷" to "a little stuffy"
    )
    private val things = Words(
        "外套" to "a coat", "雨伞" to "an umbrella", "伞" to "your umbrella",
        "钥匙" to "your keys", "身份证" to "your ID card", "护照" to "your passport",
        "手机" to "your phone", "充电器" to "your charger", "水" to "water",
        "围巾" to "a scarf", "帽子" to "a hat", "口罩" to "a mask", "手套" to "gloves",
        "电脑" to "your computer", "文件" to "the documents", "门卡" to "your key card"
    )
    private val place = Words(
        "地铁站" to "subway station", "火车站" to "train station", "公交站" to "bus stop",
        "机场" to "airport", "酒店" to "hotel", "洗手间" to "restroom", "出口" to "exit",
        "入口" to "entrance", "售票处" to "ticket office", "电梯" to "elevator", "服务台" to "service desk",
        "停车场" to "parking lot", "医院" to "hospital", "药店" to "pharmacy", "博物馆" to "museum"
    )

    // Keep the operator, object, recipient, order and date as separate slots.
    // Neither direction infers a recipient from an omitted one.
    private val checks = Words(
        "确认" to "confirm", "核对" to "verify", "检查" to "check",
        "查看" to "review", "更新" to "update", "修改" to "revise",
        "整理" to "organize", "准备" to "prepare", "打印" to "print",
        "保存" to "save", "下载" to "download", "上传" to "upload"
    )
    private val objects = Words(
        "订单" to "order", "清单" to "list", "文件" to "file", "报告" to "report",
        "合同" to "contract", "发票" to "invoice", "账单" to "bill", "表格" to "form",
        "文档" to "document", "邮件" to "email", "附件" to "attachment",
        "材料" to "materials", "日程" to "schedule", "行程" to "itinerary",
        "时间" to "time", "日期" to "date", "地址" to "address", "金额" to "amount",
        "会议记录" to "meeting notes", "会议纪要" to "meeting minutes",
        "报价单" to "quotation", "申请表" to "application form", "收据" to "receipt"
    )
    private val recipients = Words("我" to "me", "我们" to "us", "他" to "him", "她" to "her", "他们" to "them")
    private val document = Words(*mapOf(
        "材料" to "set of materials", "文件" to "document", "报告" to "report", "申请表" to "application form",
        "合同" to "contract", "清单" to "list", "发票" to "invoice", "报价单" to "quotation"
    ).flatMap { (item, noun) ->
        listOf("这份$item" to "This $noun", "那份$item" to "That $noun")
    }.toTypedArray())
    private val approver = Words("经理" to "manager", "主管" to "supervisor", "负责人" to "person in charge",
        "客户" to "client", "老师" to "teacher", "主任" to "director")
    private val prerequisite = Words("签字" to "signs", "确认" to "confirms",
        "审核" to "reviews", "批准" to "approves", "核对" to "verifies")
    private val release = Words("寄出" to "mailed", "发送" to "sent", "提交" to "submitted",
        "打印" to "printed", "上传" to "uploaded", "归档" to "archived", "发布" to "published")
    private val forecast = Words("下雨" to "raining", "下雪" to "snowing", "刮风" to "windy", "有雾" to "foggy")
    private val travelers = Words("我" to "I", "我们" to "we", "他们" to "they")
    private val transit = Words("地铁" to "the subway", "公交车" to "the bus", "出租车" to "a taxi",
        "高铁" to "the high-speed train", "火车" to "the train", "飞机" to "a plane")
    private class Pairing(
        private val slots: List<Words>,
        zh: String, en: String,
        private val renderZh: (List<String>) -> String,
        private val renderEn: (List<String>) -> String,
        private val englishSlots: List<Words> = slots
    ) {
        private fun compile(template: String, english: Boolean): Regex {
            val fields = if (english) englishSlots else slots
            require(fields.size == slots.size && template.count { it == '#' } == slots.size)
            var i = 0
            return Regex(Regex("#").replace(template) { fields[i++].pattern(english) })
        }
        private val chinese = compile(zh, false)
        private val english = compile(en, true)
        fun apply(text: String, fromEnglish: Boolean): String? {
            val m = (if (fromEnglish) english else chinese).matchEntire(text) ?: return null
            val words = (if (fromEnglish) englishSlots else slots).mapIndexed { i, slot -> slot.lookup(m.groupValues[i + 1], fromEnglish) }
            return if (fromEnglish) renderZh(words) else renderEn(words)
        }
    }

    private const val schedule = "请(?:把|将)#(?:改到|改至|调整到|调整至)#"
    // Chinese puts the time before the action. English puts it last.
    private fun datedRequest(zh: String) = Pairing(
        listOf(actionTime, checks, objects), zh, "Please help me # the # #",
        { (action, item, date) -> "请${date}帮我$action$item" },
        { (date, action, item) -> "Please help me $action the $item $date" },
        englishSlots = listOf(checks, objects, actionTime)
    )
    private val grammar = listOf(
        // Preserve the subject, the approval prerequisite and the method of delivery independently.
        Pairing(listOf(document, approver, prerequisite, release),
            "#(?:(?:需要|要|须)?等|需经)##后才能#", "# can be # only after the # # it",
            { (item, action, who, required) -> "${item}须等$who${required}后才能$action" },
            { (item, who, required, action) -> "$item can be $action only after the $who $required it" },
            englishSlots = listOf(document, release, approver, prerequisite)),
        // Require an explicit continuing condition and a change of plan in both directions.
        Pairing(listOf(actionTime, forecast, travelers, transit),
            "如果#(?:还|仍然|仍|依然)#，#就改(?:坐|乘)#", "If it is still # #, # will take # instead",
            { (condition, date, who, vehicle) -> "如果${date}仍然$condition，${who}就改乘$vehicle" },
            { (date, condition, who, vehicle) -> "If it is still $condition $date, $who will take $vehicle instead" },
            englishSlots = listOf(forecast, actionTime, travelers, transit)),
        datedRequest("#，?请(?:帮我|为我)#(?:一下)?#"),
        datedRequest("请#(?:帮我|为我)#(?:一下)?#"),
        Pairing(listOf(checks, objects), "请(?:帮我|为我)#(?:一下)?#", "Please help me # the #",
            { (action, item) -> "请帮我$action$item" },
            { (action, item) -> "Please help me $action the $item" }),
        Pairing(listOf(checks, objects), "请#(?:一下)?#", "Please # the #",
            { (action, item) -> "请$action$item" },
            { (action, item) -> "Please $action the $item" }),
        Pairing(listOf(objects, recipients), "请(?:把|将)#发给#", "Please send the # to #",
            { (item, who) -> "请将${item}发给$who" },
            { (item, who) -> "Please send the $item to $who" }),
        Pairing(listOf(checks, objects, objects, recipients),
            "请先#(?:一下)?#，(?:再|然后)(?:把|将)#发给#", "Please # the # first, then send the # to #",
            { (action, item, doc, who) -> "请先$action$item，再将${doc}发给$who" },
            { (action, item, doc, who) -> "Please $action the $item first, then send the $doc to $who" }),
        Pairing(listOf(events, beforeClock, clock), "$schedule#",
            "Please reschedule the # for # at #",
            { (what, whenTo, hour) -> "请将${what}调整至${whenTo}${hour}" },
            { (what, whenTo, hour) -> "Please reschedule the $what for $whenTo at $hour" }),
        Pairing(listOf(events, time), schedule,
            "Please reschedule the # for #",
            { (what, whenTo) -> "请将${what}调整至${whenTo}" },
            { (what, whenTo) -> "Please reschedule the $what for $whenTo" }),
        Pairing(listOf(weather, things), "今天#，出门(?:时)?记得带#",
            "It is # today, so remember to take # when you go out",
            { (condition, thing) -> "今天${condition}，出门时记得带${thing}" },
            { (condition, thing) -> "It is ${condition} today, so remember to take ${thing} when you go out" }),
        Pairing(listOf(things), "出门(?:时)?记得带#", "Remember to take # when you go out",
            { "出门时记得带${it[0]}" }, { "Remember to take ${it[0]} when you go out" }),
        Pairing(listOf(things), "记得带#", "Remember to bring #",
            { "记得带${it[0]}" }, { "Remember to bring ${it[0]}" }),
        Pairing(listOf(actionTime, things), "#记得带#", "Remember that # you should bring #",
            { (whenTo, item) -> "${whenTo}记得带$item" },
            { (whenTo, item) -> "Remember that $whenTo you should bring $item" }),
        Pairing(listOf(place), "请问，?(?:去)?#怎么走", "Excuse me, how do I get to the #",
            { "请问，去${it[0]}怎么走" }, { "Excuse me, how do I get to the ${it[0]}" }),
        Pairing(listOf(place), "请问，?#在(?:哪里|哪儿)", "Excuse me, where is the #",
            { "请问，${it[0]}在哪里" }, { "Excuse me, where is the ${it[0]}" })
    )

    fun translate(text: String, toEnglish: Boolean): String? {
        if (text.length !in 4..120) return null
        val marks = if (toEnglish) "。！？" else ".!?"
        val stop = marks.indexOf(text.last())
        val body = if (stop < 0) text else text.dropLast(1)
        val value = grammar.firstNotNullOfOrNull { it.apply(body, !toEnglish) }
            ?: return null
        return if (stop < 0) value else value + (if (toEnglish) ".!?" else "。！？")[stop]
    }
}
