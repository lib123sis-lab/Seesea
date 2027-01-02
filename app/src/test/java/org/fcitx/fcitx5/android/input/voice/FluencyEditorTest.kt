// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class FluencyEditorTest {
    @Test fun distinguishFinalInstructionFromAlternatives() {
        for ((raw, draft) in listOf(
            "明天下午三点，哦不四点，还是五点来接我吧。" to "明天下午五点来接我吧。",
            "咱们周日早上六点半，不对，七点，还是八点半集合吧" to "咱们周日早上八点半集合吧",
            "今天十点，口误，十一点，还是下午两点见面吧。" to "今天下午两点见面吧。",
            "我的座位是十二排，哦不，是十三排，最后确认是十四排。" to "我的座位是十四排。"
        )) assertEquals(raw, draft, SpeechEditor.draft(raw,true))
        for (raw in listOf(
            "下午三点，哦不四点，还是五点来接我？",
            "下午三点，哦不四点，还是五点",
            "据说明天下午三点，哦不四点，还是五点来接我吧。",
            "请三点，哦不四点，还是二十五点接我吧。",
            "如果三点，不对，四点，还是五点见面吧。"
        )) assertEquals(raw, raw, SpeechEditor.draft(raw,true))
    }

    @Test fun updateOnlyAnExplicitRepeatedRole() {
        for ((s,t) in listOf(
            "原来约了潘舟周五在白塔渡口见改成周日不对周六地点改到雁桥旧站" to "约了潘舟周六在雁桥旧站见",
            "周一改成周二不对最后定周六" to "周六",
            "明天下午三点开会，不对，四点，改成五点。" to "明天下午五点开会。",
            "先送到北门改一下送到西门还是不对送到东门" to "先送到东门",
            "给客人留两张票说错了留三张不对留五张票" to "给客人留五张票",
            "我要二十箱牛奶更正一下是十二箱牛奶" to "我要十二箱牛奶",
            "汇报说明打印四份不对打印六份" to "汇报说明打印六份",
            "请把流程说明交给鲁芳不对交给吴佳" to "请把流程说明交给吴佳"
        )) assertEquals(s,t,SpeechEditor.draft(s,true))
    }

    @Test fun repeatedCorrectionsWithCommas() {
        for ((s,t) in listOf(
            "明天到南门等你，不对，北门，哦说错了，西门等你。" to "明天到西门等你。",
            "预约明天上午，哦不，明天下午，还是改到下周二早上。" to "预约下周二早上。",
            "报价定为120元，改成115元，最后定在108元吧。" to "报价定为108元吧。",
            "排班由小李值班，哦不，小马值班，刚确认了，由小陈值班，其他照旧。" to "排班由小陈值班，其他照旧。",
            "要是你下班的时候外面还在下雨的话，我就过去接你。" to "如果你下班时外面还在下雨，我就过去接你。",
            "嗯，我明白了。" to "嗯，我明白了。"
        )) assertEquals(s,t,SpeechEditor.draft(s,true))
        for (s in listOf("预算为100元，改成110美元，最终定在120元","他说明天到北门，不对，东门，说错了，西门",
            "今天由小周负责，哦不，小李出席，刚确定了，由小孙主持。","预约周日晚上，不对，可能周三上午，改到周五早上。"))
            assertEquals(s,null,SpokenRepairs.resolve(s))
    }

    @Test fun protectQuantitiesNamesQuotesNegationAndEmphasis() {
        assertEquals("我认为应该再想想", SpeechEditor.draft("我觉得应该再想想", true))
        for (s in listOf(
            "我真的真的非常喜欢这本书", "我没有没有说过这种话", "这是我第一次来到这里",
            "请原样输入明天改成后天不对周五","你说的是“我们我们”吧", "这件事很重要很重要",
            "他说我买三台不对买五台", "别通知主任不对通知经理", "那份资料我我我自己找",
            "你觉得要不要去", "真的非常非常感谢你"
        )) assertEquals(s,s,SpeechEditor.draft(s,true))
        for (s in listOf("订三张票，不对，改成九份文件","要五公斤不对要两千克","请他去还是请你去",
            "下周三上午九点改成下午三点不对二十五点","别给小吴留两张票不对留五张票"))
            assertEquals(s,null,SpokenRepairs.resolve(s))
    }

    @Test fun followCorrectionsWithRepeatedOrElidedActions() {
        for ((source, expected) in listOf(
            "请把纪要寄给孙主任，不对，是陈主管，最后改成何教授，其他照旧。" to "请把纪要寄给何教授，其他照旧。",
            "闭幕通知交给小贝不对小骆最后定小杨" to "闭幕通知交给小杨",
            "把门票发给姜老师，口误，周老师，我记错了，是温老师。" to "把门票发给温老师。",
            "收件人填老宋不对老关更正一下小魏" to "收件人填小魏",
            "培训在203室，不对，305室，最后确定在502室。" to "培训在502室。",
            "到六号门等我说错了八号门最后定在十号门" to "到十号门等我",
            "检票去三号窗口，不对，四号窗口，最后确定为六号窗口。" to "检票去六号窗口。",
            "请买1.5公斤苹果，不对，2.5公斤，最后改成3公斤。" to "请买3公斤苹果。",
            "后勤准备八条毛巾，不对，九条，最终确定为十二条，其他不变。" to "后勤准备十二条毛巾，其他不变。",
            "我们下周三下午两点集合，不对，四点，我记错了，是五点，地点照旧。" to "我们下周三下午五点集合，地点照旧。",
            "排练定在周五，改到周六，最后确定在下周三。" to "排练定在下周三。"
        )) assertEquals(source, expected, SpeechEditor.draft(source, true))
    }

    @Test fun preserveModalityWhenConvertingConnectedClauses() {
        for ((source, expected) in listOf(
            "我们最关心的问题呢，就是夜班还有没有人值守。" to "我们最关心夜班还有没有人值守。",
            "我想跟大家说明一下的就是，周四暂时不开放预约。" to "我想向大家说明，周四暂时不开放预约。",
            "你们的建议呢，就是先核实到场人数，然后再安排接送车辆。" to "你们的建议是先核实到场人数，再安排接送车辆。",
            "要是项目没有按时交付的话我们可能需要延后一周。" to "如果项目没有按时交付，我们可能需要延后一周。",
            "修缮工作暂时停了，主要的原因就是因为场地还没腾出来。" to "修缮工作暂时停了，主要原因是场地还没腾出来。",
            "场地续租，这件事吧，我个人感觉，可能还需要再商量。" to "关于场地续租，我认为可能还需要再商量。",
            "开幕当天交这个预算表啊只有负责人同意了我才交。" to "只有负责人同意，我才会在开幕当天交预算表。",
            "活动当天别去了旧车站我是说那边施工呢。" to "旧车站那边正在施工，活动当天就别去了。"
        )) assertEquals(source, expected, SpeechEditor.draft(source, true))
    }

    @Test fun usePooledEvidenceForFunctionWordRestarts() {
        for ((source, expected) in listOf(
            "主持人虽然虽然临时换了但流程照旧" to "主持人虽然临时换了但流程照旧",
            "他们还在还在等维修人员" to "他们还在等维修人员",
            "意见已经被被采纳了" to "意见已经被采纳了"
        )) assertEquals(source, expected, SpeechEditor.draft(source, true))
    }

    @Test fun preserveConflictingRolesAndOrdinaryAdjacentCharacters() {
        for (source in listOf(
            "不要把门票发给小顾，不对，小梁，最后定小范。",
            "本来是交给小吴，不对，通知小陆，最后改成小江。",
            "先发给小叶，不对，小田和小任，最后定小罗。",
            "到三号门集合，不对，二号线，最后定在六号门。",
            "培训在203室，不对，305层，最后确定在502室。",
            "后勤准备八条毛巾，不对，九条围巾，最终确定为十二条。",
            "后勤准备八条毛巾，不对，九双，最终确定为十二条。",
            "我听说明天三点集合，不对，四点，最后确定五点。",
            "他说明天去六号门，不对，八号门，最后定七号门。",
            "明天下午两点集合，不对，四点，最后确定下午十五点。",
            "预约周日晚上，不对，可能周三上午，改到周五早上。",
            "你说的“虽然虽然”要保留吗？",
            "大家在成都都很开心",
            "公司的年会会如期举办",
            "我一定会会这位高手",
            "天气真的真的特别好"
        )) assertEquals(source, source, SpeechEditor.draft(source, true))
    }
}
