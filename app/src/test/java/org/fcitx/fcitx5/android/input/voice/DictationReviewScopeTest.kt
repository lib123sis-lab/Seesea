// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationReviewScopeTest {
    @Test
    fun keepEquivalentLocationAndExpandedDescriptionsOutOfRoleChecks() {
        verify(false, "从此地出发。", "从这儿出发。")
        verify(false, "在那儿集合。", "在彼处集合。")
        verify(false, "拿走土豆。", "拿走马铃薯。")
        verify(true, "从此地出发。", "从彼处出发。")
    }

    @Test
    fun movingDoNotChangesThePermittedAction() {
        verify(true, "可以描花边，不要描底色。", "不要描花边，可以描底色。")
        verify(false, "可以描花边，不要描底色。", "不要描底色，可以描花边。")
    }

    @Test
    fun permissionMustStayWithTheSameClause() {
        for (action in listOf("扫描", "借阅", "复印", "打开")) {
            val source = "可以${action}书目，不能${action}原稿。"
            verify(true, source, "不能${action}书目，可以${action}原稿。")
            verify(true, source, "可以${action}原稿，不能${action}书目。")
            // Moving the entire clause preserves who is allowed to do what.
            verify(false, source, "不能${action}原稿，可以${action}书目。")
        }
        verify(true, "请勿进内厅可以去外厅", "可以进内厅请勿去外厅")
        verify(true, "下午可以画草图，禁止画插画。", "下午禁止画草图，可以画插画。")
        verify(false, "可以进大厅，不能去后门。", "可以进大厅不能去后门。")
        verify(false, "允许借阅，禁止外带。", "可以借阅，不准外带。")
        verify(false, "可以查账册，不能查底稿。", "不可以查底稿，可以查账册。")
    }

    @Test
    fun directedRolesAndExplicitOrderAreNotInterchangeable() {
        verify(true, "小韩拜托阿成订餐。", "阿成拜托小韩订餐。")
        verify(true, "我替珊珊巡场。", "珊珊替我巡场。")
        verify(true, "先检查绳索再系好背带。", "先系好背带再检查绳索。")
        verify(true, "请先测量，然后裁剪。", "请先裁剪，然后测量。")
        verify(false, "林朵和金宁商量。", "金宁和林朵商量。")
        verify(false, "小程请陆珊订花。", "请陆珊替小程订花。")
        verify(false, "请先开窗再通风。", "请先开窗，然后通风。")
        verify(false, "先排队再取号。", "请排队后取号。")
    }

    @Test
    fun preserveActorPlaceAndCargoOfAnOtherwiseIdenticalInstruction() {
        verify(true, "由嘉平负责记录。", "由映雪负责记录。")
        verify(true, "下午与小冯碰头。", "下午与小唐碰头。")
        verify(true, "从河东启程。", "从河西启程。")
        verify(true, "在码头卸货。", "在广场卸货。")
        verify(true, "出门记得带上证书。", "出门记得带上外套。")
        verify(true, "教练表示比赛延迟。", "裁判表示比赛延迟。")
        verify(false, "她说我已收到。", "她说我已经收到。")
        verify(false, "同学说我会来。", "我的同学说我会来。")
        verify(false, "由小赵负责登记。", "由赵老师负责登记。")
        verify(false, "从这里启程。", "从这儿启程。")
        verify(false, "记得带上自行车。", "记得带上单车。")
        verify(false, "出门带上照片。", "出门带上相片。")
        verify(false, "带上墨镜。", "带上太阳镜。")
    }

    @Test
    fun oppositeOperationsWithTheSameContextRequireReview() {
        verify(true, "明早开启阀门。", "明早关闭阀门。")
        verify(true, "下午六点进场。", "下午六点离场。")
        verify(true, "已收到凭证。", "已寄出凭证。")
        verify(true, "把器材借回来。", "把器材借出去。")
        verify(false, "请打开抽屉。", "请开启抽屉。")
        verify(false, "请关闭窗户。", "请关上窗户。")
        verify(false, "先开灯，然后关门。", "先把灯打开，再把门关上。")
    }

    private fun prompt(expected: Boolean, source: String, returned: String) {
        val label = "$source -> $returned"
        assertEquals(label, expected, SpokenChinese.needsReview(source, returned))
        assertEquals(label, returned, SpokenChinese.backTranslation(source, returned))
    }

    @Test
    fun plainStatementWithOnlyAnAddedPeriod() {
        prompt(false, "本周五去拿快递", "本周五去拿快递。")
        prompt(false, "花园已经开放", "花园已经开放。")
        prompt(true, "快递到了吗", "快递到了吗。")
        prompt(true, "哪天取包裹", "哪天取包裹。")
        prompt(true, "原话明天出发", "原话明天出发。")
        prompt(true, "会议结束了", "会议结束了？")
        prompt(true, "明天取货", "后天取货。")
        prompt(true, "先吃饭。再出发", "先吃饭。再出发。")
    }

    @Test
    fun literalAndPunctuationInstructionsRemainFlagged() {
        prompt(true, "结尾不要加句号", "结尾不要加句号。")
        prompt(true, "口令是青山绿水", "口令是青山绿水。")
        prompt(true, "保留文字上午十点", "保留文字上午10点")
        prompt(true, "代码是下午三点", "代码是下午3点")
        prompt(true, "能否今天交付", "能否今天交付。")
        prompt(true, "编号是上午八点", "编号是上午8点")
    }

    @Test
    fun onlyEquivalentHourNotationIsExempt() {
        prompt(false, "明天上午十点交班。", "明天上午10点交班。")
        prompt(false, "我们下午两点集合", "我们下午2点集合")
        prompt(false, "上午11点开门。", "上午十一点开门。")
        prompt(true, "上午九点登记。", "下午9点登记。")
        prompt(true, "晚上七点报到。", "晚上8点报到。")
        prompt(true, "我们上午九点去。", "上午9点去。")
        prompt(true, "原文上午九点去。", "原文上午9点去。")
        prompt(true, "上午七点半出发。", "上午7点半出发。")
        prompt(true, "上午九点和下午四点。", "上午9点和下午四点。")
        prompt(true, "明天上午九点见。", "明天上午09点见。")
        prompt(true, "单价十一点五元。", "单价11点五元。")
    }

    @Test
    fun flagCombinedPossessiveAndReportedSpeakerScopeChange() {
        verify(true, "导师说我这边已经交稿。", "我的导师说我已经交稿。")
        verify(true, "队友表示我这里还没收到。", "我们的队友表示我还没收到。")
        verify(false, "邻居说我这边已经断电。", "邻居说我已经断电。")
        verify(false, "同事说我已经下班。", "我的同事说我已经下班。")
        verify(false, "我的同事说我这边已经下班。", "我的同事说我已经下班。")
        verify(false, "同事问我这里能开会吗？", "我的同学问我能开会吗？")
        verify(false, "同事问我这里能开会吗？", "我的同事说我能开会吗？")
        verify(false, "同事问我这里能开会吗？", "我的同事问我能出发吗？")
        verify(false, "对方说“我这边已经办好”。", "我的对方说“我已经办好”。")
    }

    private fun verify(expected: Boolean, source: String, result: String) {
        val label = "$source -> $result"
        assertEquals(label, expected, DictationReviewScope.changed(source, result))
        if (expected) assertTrue(label, SpokenChinese.needsReview(source, result))
        // Existing guards may still require review for a different reason.
        assertEquals(label, result, SpokenChinese.backTranslation(source, result))
    }

    @Test
    fun compareAlignedSentencesIndependently() {
        val source = "请留意。三个备选时段供选择。"
        val result = "请留意。三次供选择。"
        assertTrue(SpokenChinese.needsReview(source, result))
        assertEquals(result, SpokenChinese.backTranslation(source, result))
    }

    @Test
    fun slotEvidence() {
        verify(true, "给了三个可选时段，任选其一。", "给了三次，任选其一。")
        verify(true, "我们列了5个日期供选择。", "我们列了5次供选择。")
        verify(true, "这四个时间点都方便。", "这四次都方便。")
        verify(true, "安排了两段时间。", "安排了二次。")
        verify(true, "五个档期任选。", "五次任选。")
        verify(true, "今天有３个时间段。", "今天有３次。")
        verify(false, "我们准备了三个时间表。", "我们准备了三次。")
        verify(false, "分析两个时间戳。", "分析两次。")
        verify(false, "第一个时间点可行。", "第一次可行。")
        verify(false, "这两个小时都在赶路。", "这两次都在赶路。")
        verify(false, "三个时段都在下午。", "三个时间段都在下午。")
        verify(false, "三个时段任选。", "两次任选。")
        verify(false, "有三个时段，预约三次。", "可以预约三次。")
        verify(false, "两个日期都可以。", "两个日期都可以，分两次。")
        verify(false, "两个时间点供选择。", "两次方。")
        verify(false, "两个时间点供选择。", "第二次。")
        verify(false, "一段时间后再讨论。", "一次讨论。")
        verify(false, "两个时段、三个档期。", "两次。")
        verify(false, "三个时段都行。", "三次检查，另外三次。")
        verify(false, "三个时段都行。", "上午或者下午。")
        verify(false, "下一段时间再去。", "下一次再去。")
        verify(false, "同一个时间。", "同一次。")
        verify(false, "仅有１个时段。", "仅有１次。")
        verify(false, "还有1个档期。", "还有1次。")
        verify(false, "这是02个时段。", "这是02次。")
        verify(false, "有三个时段，先试一次。", "先试三次。")
        verify(false, "列出3.5个时段。", "列出5次。")
        verify(false, "请看三个时间点。", "请看三次元。")
        verify(true, "十一个日期可选。", "十一次可选。")
        verify(true, "有12个候选时间点。", "有12次。")
    }
}
