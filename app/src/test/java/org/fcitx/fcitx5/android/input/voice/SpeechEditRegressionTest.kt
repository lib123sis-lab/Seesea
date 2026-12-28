// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechEditRegressionTest {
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

