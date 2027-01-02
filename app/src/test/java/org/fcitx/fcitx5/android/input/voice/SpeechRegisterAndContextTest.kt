// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechRegisterAndContextTest {
    @Test fun requestFramesConsumeOnlyMatchingPronounsAndTentativeSuffixes() {
        assertEquals("能否请您再确认一次？", SpeechPhrases.revise("您能不能麻烦您再确认一次？"))
        assertEquals("请问，明天还能登记吗？", SpeechPhrases.revise("我是想问问看，明天还能登记吗？"))
        assertEquals("请问，今天还能预约吗？", SpeechPhrases.revise("我其实想了解一下，今天还能预约吗？"))
        assertEquals("请问，您是否愿意把展期延长到本月二十号？",
            SpeechEditor.draft("我想问问看，您是否愿意把展期延长到本月二十号？", true))
        assertEquals("请问，看展的人多不多，需不需要排队？",
            SpeechEditor.draft("我想问问看展的人多不多，需不需要排队？", true))
        val medical = "我想问问看病需要哪些材料？"
        assertEquals(medical, SpeechPhrases.revise(medical))
    }

    @Test fun combinePhrasesAcrossPausesAndUnpunctuatedTurns() {
        for ((raw, written) in listOf(
            "呃那个就是我这边想麻烦你帮我把前天的会议纪要给整理好然后再发我一下" to
                "麻烦你帮我把前天的会议纪要整理好，再发我一下",
            "我这边就是说可能得晚个十来分钟才能到然后你们先吃不用等我" to
                "我可能得晚个十来分钟才能到，然后你们先吃不用等我",
            "呃，那个，怎么说呢，我的看法呢就是说咱们可以过段时间再讨论一下。" to
                "我认为，我们可以过段时间再讨论一下。",
            "我们这边的话就是希望能对目前的计划做一个评估，然后呢，再看下一步怎么走。" to
                "我们希望能对目前的计划进行评估，再看下一步怎么走。",
            "麻烦您这边先对各部门的申请做一下汇总，然后呢再统一发过来。" to
                "麻烦您先对各部门的申请进行汇总，再统一发过来。",
            "请您有空的话帮我核对一下发票上的金额，千万不要着急付款。" to
                "如果您方便，请帮我核对一下发票上的金额，千万不要着急付款。",
            "今天下午呢我先去一趟银行然后再去医院拿药" to
                "今天下午，我先去一趟银行，再去医院拿药",
            "到时候的话你就直接跟小王联系就行了不用再找我了" to
                "到时候，你就直接跟小王联系就行了，不用再找我了"
        )) assertEquals(raw, written, SpeechEditor.draft(raw, true))
    }

    @Test fun avoidChangingFocusRecipientPlaceAndLiteralObject() {
        for (raw in listOf(
            "这个是我们这边的地图，你那边看得清楚吗？",
            "我真的真的很想去，也很想和你说说话。",
            "我觉得就是他拿了我的票。",
            "我就是想你了，不是要你来。",
            "我在想你这边是不是比我们这边冷。",
            "我不想麻烦你去做这些事情。",
            "如果听妈妈的话那我早就换了工作。",
            "请你把钱给准备好出门的人。",
            "我想跟你确认一下的原因是我怕时间来不及。",
            "这份材料要交给检查站的人保管。",
            "请把这张卡给处理好账单的工作人员。",
            "我想跟您讨论一下子弹的价格。",
            "我想跟你商量一下周末的活动。",
            "我想跟你说的话都写在信里了。"
        )) assertEquals(raw, raw, SpeechEditor.draft(raw, true))
    }

    @Test fun removeStackedFillersAndKeepTheSpeakersRequest() {
        for ((raw, written) in listOf(
            "嗯，那个，就是说，我这边呢，想问一下，从南门进去以后怎么才能找到图书馆啊？" to
                "请问，从南门进去以后如何才能找到图书馆？",
            "呃，那个，我个人的话呢，打算先把这几页校对完，然后呢，再给陈老师发邮件。" to
                "我打算先把这几页校对完，再给陈老师发邮件。",
            "我想问一下明天下午能不能办理异地取票？" to
                "请问，明天下午能否办理异地取票？",
            "我想咨询一下，办临时身份证需不需要预约啊？" to
                "请问，办临时身份证是否需要预约？",
            "我想请教一下这台仪器要怎么才能重新启动呀？" to
                "请问，这台仪器如何才能重新启动？",
            "我们这边的话呢，准备先核对3月16日的费用，然后再把原件寄给顾师傅。" to
                "我们准备先核对3月16日的费用，再把原件寄给顾师傅。",
            "我觉得我觉得这件事可能还得等两天。" to
                "我认为这件事可能还得等两天。",
            "嗯，呃，那个，我最近一直就是在等银行确认，不能再拖了。" to
                "我最近一直在等银行确认，不能再拖了。",
            "如果快递今天还没到的话，那我这边就先不发货了，等到了以后再通知你。" to
                "如果快递今天还没到，我就先不发货了，等到了以后再通知你。",
            "嗯，那个，就是说，我现在还有一个问题，就是明天早上那个会到底几点开始啊？" to
                "请问，明天早上那个会到底几点开始？",
            "我现在的一个想法是这样的，就是咱们可不可以先去一趟医院，然后再来决定后面的事情？" to
                "我现在有个建议：咱们是否可以先去一趟医院，再来决定后面的事情？"
        )) assertEquals(raw, written, SpeechEditor.draft(raw, true))
    }

    @Test fun protectIntentionLocationAndReportedWords() {
        for (s in listOf(
            "我想问一下李老师什么时候有空，但是一直没有机会。",
            "我这边的温度明显比你那边高。",
            "我个人账户的钱暂时不能取出来。",
            "我不知道她什么时候才有空。",
            "他说我个人觉得今天不合适。",
            "原话是我想问一下这件事能不能办。",
            "“我想问一下”是我常用的开场白。",
            "我想问一下医生这药要不要吃。",
            "我想问一下路人哪里有公交车。",
            "我想问他今天能不能来。",
            "嗯，我明白了。",
            "我觉得我觉得这四个字念起来有些不自然。",
            "我昨天说我个人觉得你不应该去。"
        )) assertEquals(s, s, SpeechEditor.draft(s, true))
    }

    @Test fun linkPlansConditionsAndRestartsWithoutInventingFacts() {
        for ((raw, written) in listOf(
            "情况是这样的，我们还没收到3月的清单，所以暂时不能付款。" to
                "我们还没收到3月的清单，所以暂时不能付款。",
            "我们的想法呢，就是一方面先把预算核实，另一方面请李经理确认日期。" to
                "我们的想法是，一方面先把预算核实，另一方面请李经理确认日期。",
            "我们想向您确认一下的问题就是，原来的证件还能不能继续用？" to
                "我们想向您确认，原来的证件还能不能继续用？",
            "还有一件事情呢，就是请您周六带上收据，因为窗口要查原件。" to
                "另外，请您周六带上收据，因为窗口要查原件。",
            "要是下班前还没回信的话我就打个电话不然明早可能来不及。" to
                "如果下班前还没回信，我就打个电话，否则，明早可能来不及。",
            "我有个顾虑，就是如果明天还下雨的话，大家就没法准时出发。" to
                "我担心，如果明天还下雨，大家就没法准时出发。",
            "目前的情况呢，就是发票还没到，所以我们不能签收。" to "目前的情况是发票还没到，因此，我们不能签收。",
            "我准备，我准备等明天报告出来再作决定。" to "我准备等明天报告出来再作决定。",
            "请把这份，把这份报告交给王老师。" to "请把这份报告交给王老师。",
            "我认为目前我认为还不能调价。" to "我认为目前还不能调价。",
            "小时候的话，我经常到湖边去看水鸟。" to "小时候，我经常到湖边去看水鸟。",
            "我特特别担心路上的人会受伤。" to "我特别担心路上的人会受伤。",
            "因因为我还没有拿到车票，所以不能进站。" to "因为我还没有拿到车票，所以不能进站。"
        )) assertEquals(raw, written, SpeechEditor.draft(raw, true))
    }

    @Test fun preserveLiteralsNamesEmphasisAndReportedSpeech() {
        for (s in listOf(
            "我最喜欢的歌词是我，我想再听一遍。",
            "今天我真的真的很高兴。",
            "如果你听老师的话，我就放心了，不然我会很担心。",
            "当当时装店开在人民路上。",
            "他说我有一个顾虑，就是如果明天还下雨的话，大家就没法准时出发。",
            "我觉得其实我觉得这六个字很别扭。",
            "我拿着这份，这份报告的署名是谁？",
            "这台机器叫做可可能量转换器。",
            "我说了三遍那句话，非常非常非常重要。"
        )) assertEquals(s, s, SpeechEditor.draft(s, true))
    }

    @Test fun connectIdeasWithoutChangingTheOrderOrCertainty() {
        for ((raw, expected) in listOf(
            "我的建议呢，就是说，如果陈工周五能赶到的话，我们先检查设备，然后呢，再决定是否签收。" to
                "我建议，如果陈工周五能赶到，我们先检查设备，再决定是否签收。",
            "我们目前担心的问题呢，就是要是到6月12日钱还没到账的话，李明可能无法按时交付。" to
                "我们目前担心，如果到6月12日钱还没到账，李明可能无法按时交付。",
            "我现在想确认的事情呢，就是这笔1.25万元的款项到底有没有打到吴佳的账户？" to
                "我现在想确认这笔1.25万元的款项到底有没有打到吴佳的账户？",
            "我们之所以暂时没有签字呢，主要的原因就是因为双方还没核实金额。" to
                "我们暂时没有签字，主要原因是双方还没核实金额。",
            "这份合同呢，我们目前还没办法签字，主要是因为甲方还没有提供附件。" to
                "关于这份合同，我们目前还没办法签字，主要原因是甲方还没有提供附件。",
            "呃，这个意见还需要进一步讨论。" to "这个意见还需要进一步讨论。",
            "这个决定需要征得嗯大家的同意。" to "这个决定需要征得大家的同意。"
        )) assertEquals(raw, expected, SpeechEditor.draft(raw, true))
    }

    @Test fun retainTheSpeakerAndModalityAcrossClauses() {
        for ((raw, expected) in listOf(
            "我的意思是，要是下午还有大雾的话，我们可能赶不上末班船了。" to
                "我的意思是，如果下午还有大雾，我们可能赶不上末班船了。",
            "就我自己而言呢，我倾向于取消聚会，不过最后还是听大家的。" to
                "我倾向于取消聚会，不过最后还是听大家的。",
            "就现在的情况来说，我个人建议周五之前先别签合同，等律师看过再决定。" to
                "从现在的情况看，我建议周五之前先别签合同，等律师看过再决定。",
            "这么说吧，就是那份协议我们讨论过了，暂时不能接受。" to
                "关于那份协议，我们讨论过了，暂时不能接受。"
        )) assertEquals(raw, expected, SpeechEditor.draft(raw, true))
    }

    @Test fun joinStepsAndPreserveConditionalListsAndMentions() {
        for ((raw, expected) in listOf(
            "明天我们安排三项任务，首先盘点仓库，接着记录差异，最后通知供应商。" to
                "明天我们安排三项任务：首先，盘点仓库；其次，记录差异；最后，通知供应商。",
            "我们想确认的是，原定4月6日发放的资料，现在到底由谁接收？" to
                "我们想确认，原定4月6日发放的资料，现在究竟由谁接收？",
            "我目前主要卡在审批这个环节，因此后续的时间还没办法确定。" to
                "我目前主要受阻于审批环节，因此，后续的时间还无法确定。",
            "这样吧大家还是得把退货单先核实，其他的再交给小王。" to
                "这样吧，大家还是需要先把退货单核实，其他的再交给小王。"
        )) assertEquals(raw, expected, SpeechEditor.draft(raw, true))
        for (s in listOf("明天我安排三件事，首先看天气，如果下雨，然后再决定，最后才订票。",
            "我爱你我爱你我爱你。", "我想保留那个嗯字和那个呃字。", "歌词是我我我不想长大。",
            "我刚刚写了我我两个字。", "这份文件真的真的非常重要。", "你说的那三个三个一组是什么意思？"))
            assertEquals(s, s, SpeechEditor.draft(s, true))
    }

    @Test fun retainAcknowledgementsReportedSpeechAndSoundNames() {
        for (text in listOf(
            "他刚刚嗯了一声就离开了。",
            "连续打呃可能是呃逆的症状。",
            "嗯，我已经收到通知了。",
            "他问我现在想确认的事情呢，就是财务到底有没有收到这笔钱？",
            "请保留原话，我担心的是，如果下雨的话，明天可能没法出发。"
        )) assertEquals(text, text, SpeechEditor.draft(text, true))
    }

    @Test fun preserveTheSpeakersPositionAndBothClauses() {
        for ((raw, written) in listOf(
            "嗯，我个人的看法呢，就是说，虽然预算不够，但是呢，我们还是应该先核实报价。" to
                "我认为，虽然预算不够，但我们还是应该先核实报价。",
            "我的意思就是说呢，先让陈工检查线路，然后呢，再请周工签字。" to
                "我的意思是先让陈工检查线路，再请周工签字。",
            "我们之所以暂时没有发货呢，主要是因为货款还没到账。" to
                "我们暂时没有发货，主要原因是货款还没到账。",
            "我个人的意见吧就是先确认3月15日的机票然后再订酒店" to
                "我的意见是先确认3月15日的机票，再订酒店",
            "我个人的看法呢，就是说，李明可能不会在6月12日支付1.25万元。" to
                "我认为，李明可能不会在6月12日支付1.25万元。",
            "这个计划已经讨论过了，然后我觉得可以先试两周。" to
                "这个计划已经讨论过了，我认为可以先试两周。"
        )) assertEquals(raw, written, SpeechEditor.draft(raw, true))
    }

    @Test fun avoidRemovingTheReferentOrStrengtheningAnImpression() {
        for ((raw, expected) in listOf(
            "请把那个嗯盒子交给陈老师。" to "请把那个盒子交给陈老师。",
            "我看到那个呃行李箱还在门口。" to "我看到那个行李箱还在门口。",
            "先把嗯那个地址发给王工。" to "先把那个地址发给王工。",
            "我我觉得还是留到周五再说吧。" to "我觉得还是留到周五再说吧。",
            "我感觉最近这几天有点不舒服。" to "我感觉最近这几天有点不舒服。",
            "我感觉还是有点头晕。" to "我感觉还是有点头晕。",
            "就是说我还得自己去办吗？" to "就是说我还得自己去办吗？",
            "那个嗯哼的声音是从哪里传来的？" to "那个嗯哼的声音是从哪里传来的？"
        )) assertEquals(raw, expected, SpeechEditor.draft(raw, true))
    }

    @Test fun keepLiteralAndUncertainContent() {
        for (s in listOf("她说我的意思就是说呢，先核实材料，然后呢，再上报。",
            "《我觉得吧，这个方案可以》是书名。", "我个人的意见呢，就是说，真的应该现在付款吗？",
            "我的意思就是说呢，先不签字，然后再说？", "请原样保留我个人的看法呢，就是说，陈工可能不会付款。",
            "我认为，李明可能不会在6月12日支付1.25万元。"))
            assertEquals(s,s,SpeechEditor.draft(s,true))
    }

    @Test fun contextualCorrectionRespectsLiteralMentionsAndMeals() {
        for (s in listOf("请原样保留请登陆网站。", "登陆网站这四个字怎么写？", "图书馆的员工几点开饭？",
            "博物馆的志愿者几点开饭？", "我在回忆时间定在哪一天。", "他说请再这里签名。", "请登陆网站还是登录网站？"))
            assertEquals(s,s,VoiceContext.correct(s,emptyList()))
        for ((s, result) in listOf("请核队一下订单号。" to "请核对一下订单号。", "请在附件里查受文件。" to "请在附件里查收文件。")) {
            assertEquals(s,result,VoiceContext.correct(s,emptyList()))
            assertEquals(s,s,VoiceContext.correct(s,listOf(s)))
        }
    }

    @Test fun indirectQuestionsAreNotRequestsAndMeasurementsStayWhole() {
        for ((input, expected) in listOf(
            "老师问我能不能参加" to "老师问我能不能参加。",
            "小王问我会议是几点" to "小王问我会议是几点。",
            "请问明天能不能参加" to "请问明天能不能参加？",
            "你能告诉我会议是几点吗" to "你能告诉我会议是几点吗？",
            "出发日期是2027年3月15日地点不变" to "出发日期是2027年3月15日，地点不变。",
            "第一段长3米第二段长12.5米第三段长8米" to "第一段长3米，第二段长12.5米，第三段长8米。",
            "第一件重2.75公斤第二件重3.5公斤" to "第一件重2.75公斤，第二件重3.5公斤。"
        )) assertEquals(input,expected,VoiceRulePunctuator.finish("cn",input))
    }
}
