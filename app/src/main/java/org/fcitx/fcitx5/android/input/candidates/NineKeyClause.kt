// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Complete the whole input only. Categories constrain which predicates accept each object. */
internal object NineKeyClause {
    private fun terms(spec: String) = spec.split(' ').map {
        NineKeyCandidateRules.encodeDigits(it.substringBefore('/')) to it.substringAfter('/')
    }
    private val person = terms("wo/我 ni/你 ta/他 women/我们 nimen/你们 tamen/他们 dajia/大家")
    private val day = terms("jintian/今天 mingtian/明天 houtian/后天 zhoumo/周末")
    private val period = terms("shangwu/上午 xiawu/下午 wanshang/晚上 zhongwu/中午")
    private val clock = terms("yidian/一点 liangdian/两点 sandian/三点 sidian/四点 wudian/五点 liudian/六点 qidian/七点 badian/八点 jiudian/九点 shidian/十点")
    private val activity = terms("chifan/吃饭 kaihui/开会 gongzuo/工作 xuexi/学习 huijia/回家 xiuxi/休息 jianmian/见面 chufa/出发 sanbu/散步")
    private val modal = terms("xiang/想 yao/要 keyi/可以 zhunbei/准备 dasuan/打算")
    private val together = terms("yiqi/一起")
    private val question = terms("haoma/好吗 keyima/可以吗 ma/吗")
    private val place = terms("gongyuan/公园 bowuguan/博物馆 xuexiao/学校 gongsi/公司")
    private val file = terms("wenjian/文件 baogao/报告 fangan/方案")
    private val tasks = terms("jiancha/检查 xiugai/修改 chuli/处理 fasong/发送")
    private val request = terms("qingni/请你 qingnin/请您 qing/请")
    private val help = terms("bangmang/帮忙 bangwo/帮我")
    private val thisOne = terms("zhege/这个 nage/那个 zhefen/这份 nafen/那份")
    private val patterns = listOf(
        listOf(terms("ganxie/感谢 xiexie/谢谢"), terms("ni/你 nin/您 nimen/你们 dajia/大家"),
            day, terms("bangmang/帮忙"), terms("chuli/处理 jiejue/解决 fenxi/分析"), terms("wenti/问题")),
        listOf(person, day, period, terms("chufa/出发 dongshen/动身"), terms("qianwang/前往 qu/去"),
            terms("jichang/机场 chezhan/车站 gongsi/公司 xuexiao/学校")),
        listOf(person, modal, activity),
        listOf(person, day, activity),
        listOf(person, period, activity),
        listOf(person, day, terms("qu/去 lai/来 zou/走")),
        listOf(person, terms("zoule/走了 daole/到了 huilaile/回来了 zhidaole/知道了")),
        listOf(day, terms("henhao/很好 henmang/很忙 youkong/有空 xiuxi/休息")),
        listOf(terms("tianqi/天气 xinqing/心情"), terms("bucuo/不错 henhao/很好")),
        listOf(terms("bushi/不是 buyiding/不一定"), terms("hen/很 tai/太"), terms("lijie/理解 qingchu/清楚 mingbai/明白")),
        listOf(terms("waimai/外卖 kuaidi/快递"), terms("dao/到 daole/到了 laile/来了")),
        listOf(terms("xianzai/现在 jintian/今天"), terms("jidian/几点 jihao/几号")),
        listOf(terms("shuru/输入 houxuan/候选 yuyin/语音"), terms("shuchu/输出 shezhi/设置")),
        listOf(day, period, clock, activity),
        listOf(day, period, clock, terms("gongsi/公司 huiyishi/会议室"), terms("kaihui/开会 jianmian/见面")),
        listOf(person, day, together, terms("canguan/参观"), place),
        listOf(day, person, together, activity, question),
        listOf(person, terms("xianzai/现在 yijing/已经"), terms("keyi/可以"), terms("kaishi/开始"), activity),
        listOf(request, tasks, thisOne, file),
        listOf(request, help, tasks, thisOne, file),
        listOf(person, terms("yijing/已经"), terms("wancheng/完成"), thisOne, terms("xiangmu/项目 renwu/任务"), terms("lema/了吗")),
        listOf(terms("zhege/这个 nage/那个"), terms("wenti/问题 renwu/任务"), terms("xuyao/需要 bixu/必须"),
            terms("mashang/马上 jinkuai/尽快"), terms("chuli/处理 jiejue/解决"))
    )

    fun lookup(digits: String): List<String> {
        if (digits.length !in 8..56) return emptyList()
        val results = linkedSetOf<String>()
        for (pattern in patterns) {
            fun visit(step: Int, offset: Int, text: String) {
                if (step == pattern.size) {
                    if (offset == digits.length) results.add(text)
                    return
                }
                for ((code, word) in pattern[step]) {
                    if (digits.startsWith(code, offset)) visit(step+1, offset+code.length, text+word)
                }
            }
            visit(0, 0, "")
        }
        return results.take(3)
    }
}
