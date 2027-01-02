// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Local ASR confusions. Keep uncertain, quoted and user-specified terms verbatim. */
internal object VoiceContext {
    private val venue = Regex("博物馆|美术馆|图书馆|科技馆|纪念馆|展览馆|体育馆|公园|景区|展厅|展馆|游泳馆|动物园|植物园|故宫|场馆|校门")
    private val meals = Regex("餐|员工|职工|志愿者|工作人员|队员|孩子们|同学们|师生|食堂|饭店|吃饭|做饭|做菜|午饭|晚饭|早饭|伙食|开伙|厨房|就餐|用膳|供饭|饿了")
    private val duration = Regex("""开饭时间(?:为|是|从|在)?[：:,， ]{0,2}(?:早上|上午|早晨)?([0-9]{1,2})[点时](?:整|半)?(?:起)?(?:到|至|—)(下午|晚上)([0-9]{1,2})[点时]""")
    private val literal = Regex("原样|原话|照抄|照写|逐字|不要改|别改|怎么写|[几一二三四五六]个字|错别字|写作|读作|拼写|同音|还是登录|还是登陆|(?:他|她|老师|同事|经理)(?:说|问)|在回忆|正在回忆")
    private val pairs = listOf(
        Regex("(?<=请)核队(?=(?:一下)?(?:订单号|姓名|地址|金额|日期|信息|清单|账单))") to "核对",
        Regex("(?<=请在附件里)查受(?=文件|材料|报告)") to "查收",
        Regex("回忆(?=时间(?:定在|定于|改为|改到|调整为)|室(?:预订|预约|已经|在|里)|纪要(?:发送|发给|整理|已))") to "会议",
        Regex("登陆(?=网站|账号|账户|系统|邮箱|客户端|服务器|平台)") to "登录",
        Regex("(?<=请)再(?=(?:这里|那里|此处|下方|上方|表格中|页面上)(?:填写|签名|签字|点击|输入|盖章|登记))") to "在",
        Regex("(?<=想)在(?=(?:听|看|读|问|试|说|做|播|写|检查)一(?:遍|次))") to "再",
        Regex("(?<=请)稍侯(?=一下|片刻|[，。！]|$)") to "稍候",
        Regex("(?<=请)查受(?=邮件|附件|文件)") to "查收"
    )
    private val clauses = Regex("""[^。！？!?；;
]+""")
    private val quotes = "“”‘’「」『』《》\""
    private fun broadHours(text: String): Boolean {
        val m = duration.find(text) ?: return false
        val start = m.groupValues[1].toInt()
        val end = m.groupValues[3].toInt()
        return start in 5..11 && end in 1..10 && 12 + end - start >= 5
    }

    fun correct(text: String, hotwords: List<String>): String {
        if (text.length !in 3..1500 || text.any { it in quotes } ||
            text.none { it == '开' || it == '回' || it == '登' || it == '再' || it == '在' || it == '侯' || it == '受' || it == '队' }) return text
        return clauses.replace(text) { match ->
            val source = match.value
            if (literal.containsMatchIn(source)) return@replace source
            var result = source
            if ("开饭" in source && !meals.containsMatchIn(source) && source.indexOf("开饭") == source.lastIndexOf("开饭")) {
                val at = source.indexOf("开饭")
                val near = source.substring(maxOf(0, at - 14), at).substringAfterLast('，').substringAfterLast(',')
                if ((venue.containsMatchIn(near) &&
                    (near.endsWith("几点") || near.endsWith("何时") || source.startsWith("开饭时间", at))) ||
                    broadHours(source)) result = source.replaceRange(at, at + 2, "开放")
            }
            for ((rule, replacement) in pairs) result = rule.replace(result, replacement)
            // A protected term may cross a punctuation boundary. Check offsets
            // against the original utterance, not only the current clause.
            if (result == source || hotwords.isEmpty()) return@replace result
            val start = match.range.first
            if (source.indices.any { i ->
                    source[i] != result[i] && hotwords.any { word ->
                        val at = start + i
                        word.isNotBlank() && word.length <= text.length &&
                            text.lastIndexOf(word, at) >= maxOf(0, at - word.length + 1)
                    }
                }) source else result
        }
    }
}
