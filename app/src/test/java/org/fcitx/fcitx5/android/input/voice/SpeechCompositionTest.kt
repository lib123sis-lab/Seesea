// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechCompositionTest {
    @Test fun lastValueKeepsOmittedContext() {
        for (action in listOf("剪彩", "放映", "交接")) {
            val source = "明晚七点半$action，记岔了，八点，刚刚核实了，是八点二十。"
            assertEquals(source, "明晚八点二十$action。", SpeechEditor.draft(source, true))
        }
        for ((raw, expected) in listOf(
            "请在第三页签字，我念错了，在第五页签字。" to "请在第五页签字。",
            "读书会从五楼开始，不，改到六楼，最后改为九楼。" to "读书会从九楼开始。",
            "我在六月八号报到，记错了，六月十号，最终确定六月十二号。" to "我在六月十二号报到。",
            "展厅换到第八排第四座，口误，第五排第四座，刚看错了，第七排第三座。" to "展厅换到第七排第三座。",
            "材料寄给吴工，不是吴工，是杨工。" to "材料寄给杨工。",
            "名单抄送给钱主任，刚才我念错了，唐主任，最后改成孙主任，合同另寄。" to "名单抄送给孙主任，合同另寄。",
            "先去图书馆再去体育场，顺序反了，先体育场后图书馆。" to "先去体育场再去图书馆。",
            "编号是3076，念反了，是6703。" to "编号是6703。"
        )) assertEquals(raw, expected, SpeechEditor.draft(raw, true))
    }

    @Test fun declineIncompatibleOrUncertainChains() {
        for (raw in listOf(
            "编号是3076，念反了，是6704。", "他说编号是3076，念反了，是6703。",
            "明晚七点半放映，记岔了，八点，刚刚核实了，是八点六十。",
            "今天三点复诊，口误，四点，最后确定五点手术。",
            "请在第三页签字，我念错了，在第五章签字。", "不是吴工，是杨工吗？",
            "收件人写吴工，不是吴工，是杨工还是周工？", "可能在第三层，记错了，第八层，最后改为第五层。",
            "我在六月八号报到，记错了，六月十号，最终确定六月三十一号。",
            "我只买四盒药，口误，五盒，最后改成六瓶。", "先去书店再去车站，顺序反了，先车站后饭店。",
            "他把这句话重复了一遍，怎么说呢，谁也没听懂。", "拿走那个，我要这个。", "可以是可以，但也不是不可以。",
            "如果他说的是原话，我就照原话写。", "我们那里的话，我一直都会说。"
        )) assertEquals(raw, raw, SpeechEditor.draft(raw, true))
    }

    @Test fun preserveDependentClausesWhenComposing() {
        for ((raw, expected) in listOf(
            "怎么说呢，仓库的门嘛，修好是修好了，不过呢，锁还没换。" to "仓库的门，修好了，不过，锁还没换。",
            "我们还是坐地铁吧，我的意思是，要是高架还堵着的话。" to "如果高架还堵着，我们还是坐地铁吧。",
            "要是雨还没停的话呢，我们就先别出去，然后呢，等雨停了再走。" to "如果雨还没停，我们就先别出去，然后，等雨停了再走。",
            "呃那个，志愿者准备，呃，准备把展板收起来。" to "志愿者准备把展板收起来。",
            "我觉得吧，怎么说呢，排练暂时还得再考虑考虑。我们周六下午两点彩排，口误，三点，最后确认四点。" to
                "我认为排练暂时还需要再考虑一下。我们周六下午四点彩排。"
        )) assertEquals(raw, expected, SpeechEditor.draft(raw, true))
    }
    @Test fun finalCountKeepsItsReason() {
        assertEquals("算上备用的，请印四十五本。", SpeechEditor.draft("请印四百本，不对，四十本，算上备用的最后印四十五本。", true))
        assertEquals("收费标准是每人十五元。", SpeechEditor.draft("收费标准是每人三十元，不对，每人二十元，最后确认是每人十五元。", true))
        assertEquals("我认为，我们需要先明确这笔费用由谁承担。", SpeechEditor.draft("我个人吧其实是觉得呢，咱们得先弄明白这笔费用到底是由谁来承担的。", true))
    }
}
