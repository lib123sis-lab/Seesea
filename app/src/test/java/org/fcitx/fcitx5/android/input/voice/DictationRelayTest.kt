// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class DictationRelayTest {
    @Test fun preserveTheChosenDestinationAndSpeakerWithoutGuessingNames() {
        for ((source, candidate) in listOf(
            "我们准备前往恒安路。" to "我们准备前往横安路。",
            "约在和平路口等你。" to "约在平安路口等你。",
            "我会去河口镇。" to "我会去河口镇北门。",
            "她明天去湖滨。" to "他明天去湖滨。",
            "我会把行李送到河滨大厦。" to "我会把行李送到大厦。",
            "请确认航班时间。" to "请确认出发时间。",
            "请查询班车时刻。" to "请查询时间。",
            "共十三盒。" to "一共十三盒巧克力。",
            "可能会下雪。" to "会下雪。",
            "建议先试一下。" to "必须先试一下。"
        )) {
            assertTrue(source, SpokenChinese.needsReview(source, candidate))
            assertEquals(candidate, SpokenChinese.backTranslation(source, candidate))
        }
        for ((source, candidate) in listOf(
            "咱们明天去码头。" to "明天我们去码头。",
            "我在南门接你。" to "我会在南门接你。",
            "我们的老师到了。" to "老师到了。",
            "准备前往上海。" to "打算去上海。",
            "你应该核实。" to "您应当核实。",
            "相纸一共十二张。" to "总共十二张相纸。",
            "共六台。" to "六台即可。",
            "请确认航班起飞时间。" to "请核对航班的出发时间。"
        )) assertFalse(source, DictationIntent.detailChanged(source, candidate))
    }

    @Test fun onlyRestoreAnOmittedMovementVerbWithIdenticalArguments() {
        assertEquals("把三袋搬回来。", SpokenChinese.backTranslation("搬回三袋。", "把三袋回来。"))
        assertEquals("请将26盒拿进去！", SpokenChinese.backTranslation("请拿进去26盒！", "请将26盒进去！"))
        for (candidate in listOf("把三袋回去。", "把七袋回来。", "把三袋米回来。", "把三瓶回来。",
            "先把三袋回来。", "把三袋送回来。", "把三袋回来？", "不要把三袋回来。")) {
            assertEquals(candidate, SpokenChinese.backTranslation("搬回三袋。", candidate))
        }
        assertEquals("把三袋回来。", SpokenChinese.backTranslation("不要搬回三袋。", "把三袋回来。"))
    }

    @Test fun warnAboutNewLimitsOrACompletedActionWithoutRewritingEitherChoice() {
        for ((request, report) in listOf(
            "先寄26箱。" to "仅寄26箱。",
            "先寄26箱。" to "寄出了26箱。",
            "至少准备三套。" to "准备三套。",
            "最多留两台。" to "最少留两台。",
            "交付十二批。" to "已经交付十二批。"
        )) {
            assertTrue(SpokenChinese.needsReview(request, report))
            assertEquals(report, SpokenChinese.backTranslation(request, report))
            assertTrue(SpokenChinese.needsReview(report, request))
        }
        assertFalse(DictationIntent.scopeChanged("给我一只杯子。", "给我一个杯子。"))
        assertFalse(DictationIntent.scopeChanged("已经寄出了26箱。", "寄出了26箱。"))
        assertFalse(DictationIntent.scopeChanged("准备三只收纳箱。", "准备三个收纳箱。"))
    }

    @Test fun warnIfAmountOrRecipientChangedWithoutSuppressingTheResult() {
        assertTrue(SpokenChinese.needsReview("先留24套。", "先留24台。"))
        assertTrue(SpokenChinese.needsReview("先留24套。", "先留24sets。"))
        assertTrue(SpokenChinese.needsReview("把车票转给陆医生。", "把车票转给卢医生。"))
        assertFalse(SpokenChinese.needsReview("通知Tim送3箱。", "通知Tim送3箱。"))
    }

    @Test fun addedInstructionsAreHeldUntilReviewButStillSelectable() {
        val relay = DictationRelay()
        val id = relay.begin("转交王老师。")
        assertTrue(relay.remember(id, "Give this to Mr. Wang."))
        val meta = "翻译为地道中文：交给王老师。"
        assertNull(relay.streaming(id, meta))
        assertEquals(meta, relay.preview(id, meta))
        assertTrue(SpokenChinese.needsReview("转交王老师。", meta))
        assertTrue(relay.finish(id, true))
        assertNull(relay.preview(id, meta))
    }

    @Test fun retryUsesTheValidatedFirstLegOnlyForTheSameUtterance() {
        val relay = DictationRelay()
        val id = relay.begin("我会通知您。")
        assertNull(relay.preview(id, "我会通知您。"))
        assertFalse(relay.remember(id, "我会通知您。"))
        assertTrue(relay.remember(id, "I will notify you."))
        assertNull(relay.preview(id, "I will"))
        assertEquals("我会", relay.preview(id, "我会"))
        assertTrue(relay.finish(id, false))
        assertFalse(relay.current(id))
        val retry = relay.begin("我会通知您。")
        assertEquals("I will notify you.", relay.english(retry))
        assertNull(relay.preview(id, "旧结果"))
        assertFalse(relay.finish(id, true))
        assertEquals("我会通知您。", relay.preview(retry, "我会通知您。"))
        assertTrue(relay.finish(retry, true))
        assertFalse(relay.finish(retry, true))
        assertNull(relay.english(relay.begin("我会通知您。")))
    }

    @Test fun staleRepliesCannotCrossBoundaries() {
        val relay = DictationRelay()
        val a = relay.begin("今天见。")
        assertTrue(relay.remember(a, "See you today."))
        val b = relay.begin("明天见。")
        assertNull(relay.english(b))
        assertFalse(relay.remember(a, "Yesterday."))
        assertFalse(relay.finish(a, false))
        assertTrue(relay.remember(b, "See you tomorrow."))
        assertTrue(relay.finish(b, false))
        relay.clear()
        assertNull(relay.english(relay.begin("明天见。")))
    }
}
