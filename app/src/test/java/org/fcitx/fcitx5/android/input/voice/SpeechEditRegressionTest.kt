// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechEditRegressionTest {
    @Test fun retainAmbiguousSignAndImpossibleDateOrClockCorrections() {
        for (text in listOf(
            "项目费用为-3元不对是4元", "气温是−5度不对是6度", "这个值是负 5米不对是6米",
            "开会时间是3月16号不对是4月31号", "开会时间是5月4日不对是6月32日",
            "开会定在10:30不对是25:90", "会议改到10:30不对是12:75",
            "开会改到十点不对是二十五点", "活动改到五月一日不对是二月三十日",
            "会议定在上午十点，不对，会议定在下午四点八十分"
        )) {
            assertEquals(text, text, SpeechEditor.local(text))
            assertEquals(text, text, SpeechEditor.draft(text, true))
        }
        for ((a,b) in listOf(
            "开会时间是10:30不对是12:50" to "开会时间是12:50",
            "开会改到十点不对是十一点" to "开会改到十一点",
            "活动改到五月一日不对是二月二十九日" to "活动改到二月二十九日",
            "活动改到五月一日上午九点不对是六月二日上午十点零五分" to "活动改到六月二日上午十点零五分"
        )) assertEquals(a, b, SpeechEditor.draft(a, true))
    }

    @Test fun preserveVerbatimRequestsAndDoNotAddACommaAfterTheLastWord() {
        for (text in listOf("请原样转发，我这边目前没有办法参加。", "请原样输入，麻烦您抽个空核对时间。",
            "客户说我这边目前没有办法参加。", "会议推迟是由于天气的原因。"))
            assertEquals(text, text, SpeechEditor.draft(text, true))
        assertEquals("由于天气，我们决定延期。", SpeechEditor.draft("由于天气的原因，我们决定延期。", true))
    }
    @Test fun formalDraftKeepsUncertaintyAndNumbers() {
        assertEquals("请您抽空核对12月3日的金额。", SpokenChinese.suggest("麻烦您抽个空核对12月3日的金额。", true))
        assertEquals("我会提前通知您。", SpokenChinese.suggest("我到时候会提前跟您说一声。", true))
        assertEquals("我认为，可能还需要3天。", SpokenChinese.suggest("我觉得吧，可能还需要3天。", true))
        assertEquals("我不会提前跟您说一声。", SpokenChinese.suggest("我不会提前跟您说一声。", true))
    }

    @Test fun choiceAndPunctuation() {
        assertEquals(false, SpeechEditor.needsChoice("今天出发", "今天，出发。"))
        assertEquals(false, SpeechEditor.needsChoice("原话", ""))
        assertEquals(true, SpeechEditor.needsChoice("请联系林老师不对联系杨老师", "请联系杨老师"))
        assertEquals("我们出发吧。", VoiceRulePunctuator.finish("zh","我们出发吧"))
        assertEquals("票价3.5元吗？", VoiceRulePunctuator.finish("zh","票价3.5元吗"))
        assertEquals("请通知段勇", SpeechEditor.local("请通知顾婷不对通知段勇"))
        assertEquals("请转给谢良", SpeechEditor.local("请转给卢宁不对转给谢良"))
        assertEquals("今晚你付给我36元。", SpeechEditor.local("今晚我付了36元，说反了，是你付给我36元。"))
    }
    @Test fun questionsAndExplicitRepairs() {
        for ((a,b) in listOf("我不知道他有没有来" to "我不知道他有没有来。", "你有没有时间" to "你有没有时间？",
            "什么都没有" to "什么都没有。","请问车站在哪里" to "请问车站在哪里？",
            "请问句号怎么打" to "请问句号怎么打？", "你坐下吧" to "你坐下吧。")) {
            assertEquals(b,VoiceRulePunctuator.finish("zh",a))
            assertEquals(b,VoiceRulePunctuator.finish("zh",b))
        }
        assertEquals("把文件发给刘经理，邮件先别发。", SpeechEditor.local("把邮件发给刘经理，哦不，我说的是文件，邮件先别发。"))
        assertEquals("姓名填王立。",SpeechEditor.local("姓名填王利，不是利益的利，是站立的立，王立。"))
        assertEquals("第二页留着，删第一页和第五页吧。",SpeechEditor.local("把第一页和第二页删掉，第二页留着，删第一页和第五页吧。"))
    }
    @Test fun conversationalDrafts() {
        val samples = mapOf(
            "嗯，我想问一下，地铁站在哪里。" to "请问，地铁站在哪里？",
            "我这边已经弄好了，回头我会发给你一下。" to "我已经处理好了，稍后我会发给你。",
            "我想跟大家说一下，明天上午十点开会。" to "各位，明天上午十点开会。",
            "我要去西湖，不对，我要去灵隐寺。" to "我要去灵隐寺。",
            "我想麻烦您帮我看一下这份报告。" to "麻烦您帮我查看这份报告。",
            "你能不能帮我看一下这个方案？" to "能否帮我查看这个方案？",
            "我们这边还没有收到。" to "我们这边还没有收到。",
            "我个人觉得咱们可以先讨论一下。" to "我认为我们可以先讨论一下。",
            "我想跟大家汇报一下进度，目前已经完成了三项。" to "进展如下：目前已经完成了三项。",
            "我这边预计明天上午10点到，不会提前。" to "我预计明天上午10点到，不会提前。"
        )
        for ((source,expected) in samples) assertEquals(source, expected, SpeechEditor.draft(source,true))
        for (raw in listOf("明天上午十点开会。","那个沙发不错。","他说我这边已经弄好了。",
            "不要改我这边已经弄好了这句话。","原话是我想问一下怎么走。","合同先别发。","我不知道他有没有来。",
            "请按原话输入，嗯，我想问一下交通情况。","我去东门，不对劲。","张老师说请联系李老师，不对，联系林老师。"))
            assertEquals(raw,raw,SpeechEditor.draft(raw,true))
    }

    @Test fun writtenRequests() {
        for ((source, expected) in listOf(
            "我有个问题想请教一下，地铁站在哪里。" to "请问，地铁站在哪里？",
            "这个方案的话，我们这边已经弄好了，然后我会发给你一下。" to "关于这个方案，我们已经处理好了。我会发给你。",
            "我想跟大家同步一下安排，明天上午十点开会。" to "大家，安排如下：明天上午十点开会。",
            "我感觉吧，咱们可以先检查一下。" to "我认为我们可以先检查一下。",
            "请保留原话，我有个问题想请教一下。" to "请保留原话，我有个问题想请教一下。"
        )) assertEquals(source, expected, SpeechEditor.draft(source, true))
    }

    @Test fun formalAndBackTranslation() {
        assertEquals("我已处理完毕。", SpokenChinese.backTranslation("我已经处理好了。", "我已经完成了它。"))
        assertEquals("我已处理完毕。", SpokenChinese.backTranslation("我已经处理好了。", "我已经处理过了。"))
        assertEquals("我已经完成了它。", SpokenChinese.backTranslation("我已经完成了它。", "我已经完成了它。"))
        assertEquals("我建议我们先核对数据。", SpeechEditor.draft("我的建议就是我们先核对数据。", true))
        assertEquals("我正在核对金额。", SpeechEditor.draft("我这边目前正在核对金额。", true))
    }

    @Test fun formalizeRequestsAndCompoundUpdates() {
        for ((source, expected) in listOf(
            "我想跟大家简单汇报一下目前的项目进展，第一阶段已经完成。" to "大家，项目进展如下：第一阶段已经完成。",
            "我这边刚刚把这份合同核对完了，然后我会发给你一下。" to "我刚完成这份合同的核对。我会发给你。",
            "我这边目前没有办法参加，麻烦您再确认一下明天的时间。" to "我目前无法参加，请您再确认明天的时间。",
            "我想麻烦您抽个空确认一下时间。" to "请您抽空确认一下时间。",
            "我们会尽快给您一个答复，如果有什么问题的话，可以随时跟我联系。" to "我们会尽快回复您，如有问题，可以随时联系我。",
            "我需要再跟您核实一下会议地点。" to "我需要再向您核实会议地点。",
            "我想向您了解一下，周一上午9点是否有车。" to "请问，周一上午9点是否有车？"
        )) assertEquals(source, expected, SpeechEditor.draft(source, true))
        for (raw in listOf("他说我这边目前没有办法参加。", "请原文转发我想跟您了解一下。",
            "我没有答应提前通知他。", "请不要修改3.5公里和35公里。", "保留原话，我刚刚把合同核对完了。"))
            assertEquals(raw, raw, SpeechEditor.draft(raw, true))
    }

    @Test fun smoothLiteralTranslationOnlyWithSourceEvidence() {
        assertEquals("您能否帮我核对时间？", SpokenChinese.backTranslation("您能否帮我核对时间？", "您是否可以帮我核对时间吗？"))
        assertEquals("我会提前通知您。", SpokenChinese.backTranslation("我会提前通知您。", "我会提前让您知道。"))
        for ((source, translation) in listOf(
            "我会提前通知您。" to "我不会提前让您知道。",
            "我会提前通知您。" to "我们会提前让您知道。",
            "您能否帮我核对时间？" to "您是否可以帮我更改时间吗？",
            "您能否确认3月10日的费用？" to "您是否能够确认3月11日的费用吗？"
        )) assertEquals(translation, SpokenChinese.backTranslation(source, translation))
    }

    @Test fun retainIntent() {
        for (s in listOf("请不要联系方雪不对联系朱悦","我没说请联系方雪不对联系朱悦","他说我去码头接你说错了我去车站接你",
            "他说通知周经理不对通知高经理","我没说通知周经理不对通知高经理",
            "如果你去南站接我不对你去北站接我","请原样保留联系吴主任不对联系章主任",
            "请通知周经理不对通知高经理还是稍等","请通知周经理不对通知高经理不对通知严经理",
            "请联系周经理不对联系高经理吗？","大家说错了没关系","通知周经理不对通知高经理和林老师",
            "买苹果不对买苹果和梨","我要说的是“我已经，我已经”","那个位置留给我",
            "我们原来约在北站，别改成南站","再通知小潘不对通知小王还是小叶",
            "到了以后你再看一下","我今天上午不去","请把号码 0086 和 086 都保留")) {
            assertEquals(s,s,SpeechEditor.local(s))
        }
    }
    @Test fun repair() {
        val rows = mapOf("请联系方雪不对联系朱悦" to "请联系朱悦",
            "请通知何宁不对通知吴刚" to "请通知吴刚",
            "通知周经理不对通知高经理" to "通知高经理",
            "请联系林主任，说错了，联系李主任。" to "请联系李主任。",
            "你在南门等我，哦不，你在北门等我" to "你在北门等我",
            "我去码头接你说错了我去车站接你" to "我去车站接你",
            "请送到前台不对送到门口" to "请送到门口",
            "周会定在4月3日上午九点我记错月份了是5月3日上午九点" to "周会定在5月3日上午九点",
            "小潘让小朱画图，我把人说反了，是小朱让小潘画图" to "是小朱让小潘画图",
            "先准备20份，改成35份，我又数了一下，还是20份，另外再加一份" to "先准备20份，另外再加一份",
            "刚才我已经，我已经付了三十元" to "刚才我已经付了三十元",
            "灯别关，嗯，等我回来" to "灯别关，等我回来")
        rows.forEach { (source,ref) -> assertEquals(source,ref,SpeechEditor.local(source)) }
    }
}

