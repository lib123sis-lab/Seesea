// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class RegisterEditorTest {
    @Test fun contextSensitiveEdits() {
        for ((raw, expected) in listOf(
            "我这边已经联系好客户了。" to "我已经联系好客户了。",
            "我们这边需要确认人员名单。" to "我们需要确认人员名单。",
            "请大家进行一下核对，尤其要注意时间。" to "请大家核对，尤其要注意时间。",
            "那个，我想问一下图书馆怎么走？" to "我想问一下图书馆怎么走？",
            "我个人感觉这个项目可以推迟。" to "我认为这个项目可以推迟。",
            "如果方便的话，请先帮忙检查。" to "如果方便，请先帮忙检查。"
        )) assertEquals(raw, expected, RegisterEditor.revise(raw))
    }

    @Test fun protectLiteralMeanings() {
        for (s in listOf("我这边在下雨，你那边呢？","我们这边的天气一直很好。","我个人感觉身体有点不舒服。",
            "小王的话，我都记得。","拿走那个，我要这个。","我先说一下，你再补充。","然后呢，我们再去公园。","我记得他的话，我就放心了。"))
            assertEquals(s, s, RegisterEditor.revise(s))
    }

    @Test fun keepAllItemsAndTheirOrder() {
        assertEquals("这次要做的事：\n1. 订车\n2. 对人数\n3. 把发票交了",
            SpeechEditor.draft("这次要做的事有三件，第一是订车，第二是对人数，还有一个就是把发票交了。",true))
        val quote = "他说“我这边已经确认了”，我没说。"
        assertEquals(quote, SpeechEditor.draft(quote,true))
    }

    @Test fun neverInventACurrencyOrConfuseMeasures() {
        for ((s, result) in listOf(
            "三份，每份十五，不对，每份五十，运费另算。" to "三份，每份五十，运费另算。",
            "三本，每本十元，不对，每本五元。" to "三本，每本五元。",
            "给他发三百，不对，三十块钱。" to "给他发三十块钱。",
            "三本，每本十元，不对，每本五美元。" to "三本，每本十元，不对，每本五美元。",
            "两份，每本十元，不对，每本五元。" to "两份，每本十元，不对，每本五元。"
        )) assertEquals(s, result, DictationSpans.correct(s))
    }

    @Test fun preserveFactsAndRepairOnlyMatchingSlots() {
        for ((source, expected) in listOf(
            "先把借阅记录交给吴楠不对交给张柳" to "先把借阅记录交给张柳",
            "行程改成先去学校再去单位" to "行程改成先去学校再去单位",
            "请打印八份不对打印五份" to "请打印五份",
            "三箱红茶送往旅馆不对只改数量改成九箱" to "九箱红茶送往旅馆",
            "错了他问是交给吴楠不对交给张柳吗" to "错了他问是交给吴楠不对交给张柳吗",
            "我我真的真的很喜欢这本书" to "我真的真的很喜欢这本书",
            "请逐条列出第一整理资料第二联系老师第三准备材料" to "请逐条列出：\n1. 整理资料\n2. 联系老师\n3. 准备材料"
        )) assertEquals(source, expected, SpeechEditor.draft(source,true))
    }

    @Test fun moveOnlyLinkedClauses() {
        for ((s,result) in listOf(
            "预算这件事吧我觉得暂时不要提交因为数据尚未核实" to "因为数据尚未核实，我觉得暂时不要提交预算",
            "项目可能延期这件事吧我是听负责人说的" to "我听负责人说，项目可能延期",
            "别急着回复客人我说的是等经理批准了再回复" to "等经理批准后再回复客人，先别着急",
            "等一等吧出门的事要是明天刮风的话" to "如果明天刮风，出门的事就再等等吧",
            "预算做不做还不好说呢要看他们能不能及时回复" to "预算做不做还不确定，要看他们能否及时回复"
        )) assertEquals(s,result,SpeechEditor.draft(s,true))
        val quoted = "原话是“预算这件事吧我觉得暂时不要提交因为数据尚未核实”"
        assertEquals(quoted,SpeechEditor.draft(quoted,true))
    }

    @Test fun rawMaterialsAreNotVerbatimCommands() {
        val tail = "我们目前的时间还比较充足。请注意保留原始数据和每一次变更的具体时间。"
        assertEquals("我认为，" + tail, SpeechEditor.draft("我先讲一下我的想法啊，就是我觉得" + tail,true))
        for (prefix in listOf("保留原话", "请保留原句", "请原样输入", "保留原始表达")) {
            val line = prefix + "：我这边已经联系好客户了。"
            assertEquals(line, SpeechEditor.draft(line,true))
        }
    }
}
