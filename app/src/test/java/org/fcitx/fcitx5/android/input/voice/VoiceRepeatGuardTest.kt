// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceRepeatGuardTest {
    @Test fun distanceRequiresClippedStationAndUnit() {
        fun decode(s: String, delta: Float) = VoiceRepeatGuard.clean(s,
            s.map(Char::toString).toTypedArray(), FloatArray(s.length) { it * delta })
        assertEquals("离车站还有三公里", decode("离车站长还有三公里", .04f))
        assertEquals("离车站长还有三公里", decode("离车站长还有三公里", .24f))
        assertEquals("离车站长还有三分钟", decode("离车站长还有三分钟", .04f))
        assertEquals("订单编号一一二二三三三三", decode("订单编号一一二二三三三三", .04f))
    }

    @Test fun delayedTerminalEchoNeedsAClosedWordAndAClippedLead() {
        assertEquals("从南门口", clean("从南门口口", 0f,.24f,.52f,.6f,.92f))
        assertEquals("再出发。", VoiceRepeatGuard.clean("再出发发。", arrayOf("再","出","发","发"),
            floatArrayOf(.2f,.36f,.44f,.76f)))
        assertEquals("去看奶奶", clean("去看奶奶奶", 0f,.24f,.52f,.6f,.92f))
        assertEquals("十五平方米", clean("十五平方米米米", 0f,.2f,.4f,.64f,.76f,1.08f,1.24f))
        assertEquals("再试一次", clean("再试一次次", 0f,.24f,.4f,.52f,.84f))
        assertEquals("门口口", clean("门口口", .24f,.48f,.8f))
        assertEquals("再出发发", clean("再出发发", 0f,.24f,.28f,.84f))
        assertEquals("去看看", clean("去看看", .24f,.32f,.64f))
    }

    @Test fun clippedObjectRequiresBothContextAndTiming() {
        assertEquals("还有两箱", clean("还有两两箱", 0f,.28f,.4f,.44f,.8f))
        assertEquals("还有两箱", clean("还有两箱两箱", 0f,.28f,.4f,.44f,.52f,.76f))
        assertEquals("托运行李", clean("托运行行行李", 0f,.24f,.4f,.44f,.48f,.6f))
        assertEquals("检查行李吗", clean("检查行行李吗", 0f,.24f,.4f,.52f,.64f,1f))
        for (s in listOf("编号一一二二三三三", "有五五件", "两两分组", "有两两组合", "尾号三三", "行行行")) {
            assertEquals(s, clean(s, *FloatArray(s.length) { it * .04f }))
        }
        assertEquals("有两箱两箱", clean("有两箱两箱", 0f,.24f,.44f,.64f,.84f))
    }

    @Test fun shortContextEchoesRequireTimingAndBothNeighbours() {
        fun clean(s: String, step: Float = .08f) = VoiceRepeatGuard.clean(s,
            s.map(Char::toString).toTypedArray(), FloatArray(s.length) { it * step })
        assertEquals("正在处理", clean("正在在处理"))
        assertEquals("今天的安排", clean("今天天的安排"))
        assertEquals("车站附近", clean("车站站附近"))
        assertEquals("车站站长", clean("车站站长"))
        assertEquals("车站站长", clean("车站站站站长", .04f))
        assertEquals("奶奶来了", clean("奶奶奶来了", .04f))
        assertEquals("妈妈妈妈", clean("妈妈妈妈", .22f))
        assertEquals("正在在家办公", clean("正在在家办公"))
        assertEquals("正在在处理", clean("正在在处理", .24f))
    }

    @Test fun timedCalendarAndHalfHourKeepIntentionalPauses() {
        fun decode(s: String, vararg frames: Int) = VoiceRepeatGuard.clean(s,
            s.map(Char::toString).toTypedArray(), FloatArray(frames.size) { frames[it] / 25f })
        assertEquals("等我五分钟", decode("等我五五分钟", 0,13,17,19,22,31))
        assertEquals("等我五五分钟", decode("等我五五分钟", 0,13,17,25,28,32))
        assertEquals("编号五五分钟", decode("编号五五分钟", 0,13,17,19,22,31))
        assertEquals("我想想明天再告诉你", decode("我想想明天天在告诉你", 8,16,22,35,39,43,47,57,62,63))
        assertEquals("明天天在下雨", decode("明天天在下雨", 0,5,9,13,16,20))
        assertEquals("今天的气温", decode("今天今天的气温", 0,1,8,9,12,18,23))
        assertEquals("今天今天的", decode("今天今天的", 0,8,16,22,28))
        assertEquals("三点半", decode("三点半点半", 43,46,47,49,61))
        assertEquals("三点半点半", decode("三点半点半", 0,5,13,25,37))
        assertEquals("明天再说", decode("明天再再说", 26,33,37,40,45))
        assertEquals("明天天气", decode("明天天气", 0,5,7,12))
        assertEquals("明天在车站见面", decode("明天天在车车车站站见见面", 17,23,25,32,49,50,51,54,56,60,61,63))
        assertEquals("一千千瓦", decode("一千千瓦", 0,5,7,12))
    }

    @Test fun measuredUnitEchoesRequireBothTimingAndCompleteUnit() {
        fun clean(text: String, delta: Float = .08f) = VoiceRepeatGuard.clean(
            text, text.map(Char::toString).toTypedArray(), FloatArray(text.length) { delta * it })
        for (unit in listOf("平方公里", "毫秒", "美元", "千瓦", "公顷", "毫克")) {
            val repeated = "二十" + unit.first() + unit
            assertEquals("二十" + unit, clean(repeated))
            assertEquals(repeated, clean(repeated, .35f))
        }
        assertEquals("电话号码一一零", clean("电话号码一一零"))
        assertEquals("明天见", clean("明天见"))
    }

    @Test fun twoIndependentEchoesInMeasuredDistance() {
        val sample = "三三点五公公里"
        val frames = floatArrayOf(3.64f, 3.76f, 3.80f, 4.12f, 4.44f, 4.56f, 4.76f)
        fun decode(s: String) = VoiceRepeatGuard.clean(s, s.map(Char::toString).toTypedArray(), frames)
        assertEquals("三点五公里", decode(sample))
        assertEquals("三三点五公里了", decode("三三点五公里了"))
        assertEquals("三三点五一一零", decode("三三点五一一零"))
    }

    @Test fun repeatedUnitAfterDecimalUsesRealDecoderTimingWithoutChangingDigits() {
        fun clean(s: String, gap: Float): String {
            val times = FloatArray(s.length) { it * .25f }
            val at = s.indexOf("公公")
            times[at + 1] = times[at] + gap
            return VoiceRepeatGuard.clean(s, s.map(Char::toString).toTypedArray(), times)
        }
        assertEquals("三点五公里", clean("三点五公公里", .12f))
        assertEquals("三三点五公里", clean("三三点五公公里", .12f))
        assertEquals("三点五公公里", clean("三点五公公里", .4f))
        assertEquals("我公公来了", clean("我公公来了", .12f))
    }

    @Test fun separateWordBoundariesPreserveDigitRunsAndPauses() {
        val tokens = arrayOf("▁", "正", "正", "在", "▁", "写", "一", "一", "零")
        val times = floatArrayOf(.04f, .28f, .32f, .68f, .8f, .92f, 1.2f, 1.24f, 1.48f)
        assertEquals("正在写一一零", VoiceRepeatGuard.clean("正正在写一一零", tokens, times))
        times[2] = .6f
        assertEquals("正正在写一一零", VoiceRepeatGuard.clean("正正在写一一零", tokens, times))
    }

    @Test fun timeAlignmentSurvivesLatinWordPiecesWithoutGuessingHanTiming() {
        val tokens = arrayOf("看", " P", "DF", "正", "正", "在", "写")
        val times = floatArrayOf(.04f, .28f, .44f, .68f, .72f, .92f, 1.2f)
        assertEquals("看 PDF，正在写。", VoiceRepeatGuard.clean("看 PDF，正正在写。", tokens, times))
        assertEquals("看 TXT正正在写", VoiceRepeatGuard.clean("看 TXT正正在写", tokens, times))
        assertEquals("看 PDF正正在写", VoiceRepeatGuard.clean("看 PDF正正在写",
            arrayOf("看", " P", "DF", "正正", "在", "写"), times.copyOf(6)))
        assertEquals("看 PDF正正在写", VoiceRepeatGuard.clean("看 PDF正正在写",
            arrayOf("看", " P", "DF", "", "正", "在", "写"), times))
    }

    @Test fun saturationAcrossDroppedFramesStopsAtRealPause() {
        val times = floatArrayOf(.32f,.4f,.52f,.56f,.60f,.68f,.72f,.76f,.80f,.84f,.88f,1.28f,1.56f)
        assertEquals("哈哈哈哈哈", clean("哈".repeat(times.size), *times))
        assertEquals("哈哈哈哈哈", clean("哈".repeat(8),
            0f, .20f, .60f, .64f, .68f, .72f, .76f, .80f))
        assertEquals("哈".repeat(10), clean("哈".repeat(10), *FloatArray(10) { it * .12f }))
    }

    @Test fun twoFrameWordEchoBeforeNormalRecovery() {
        assertEquals("你快下来吧", clean("你快下来下来吧", 2.2f, 2.5f, 2.8f, 2.84f, 2.88f, 3.04f, 3.2f))
        assertEquals("两杯奶茶", clean("两杯奶杯奶茶", .6f, .88f, .92f, .96f, 1.12f, 1.34f))
        assertEquals("真的真的好", clean("真的真的好", 0f, .04f, .08f, .24f, .4f))
        assertEquals("那个那个", clean("那个那个", 0f, .36f, .52f, .76f))
        assertEquals("讨论讨论", clean("讨论讨论", 0f, .04f, .08f, .68f))
        assertEquals("试试看看", clean("试试看看", 0f, .04f, .08f, .24f))
        assertEquals("下来下来", clean("下来下来"))
        assertEquals("下来下来", clean("下来下来", 0f, 0f, .04f, .24f))
    }

    @Test fun onlyRepairDuplicatedPlaceValueWithAdjacentHigherUnitAndCurrency() {
        val clock = floatArrayOf(6.52f, 6.68f, 6.96f, 7f, 7.04f, 7.2f, 7.32f)
        assertEquals("一千二百元", clean("一千二百二百元", *clock))
        assertEquals("三百五十块", clean("三百五十五十块", *clock))
        for (s in listOf("尾号二二二二号", "电话二三二三号", "分批二百二百元", "一千二百二百次",
            "一千二百三百元", "二零二零年九月", "编号幺二幺二号", "一千二百二百年")) {
            assertEquals(s, clean(s, *clock))
        }
        val amount = "一千二百二百元"
        assertEquals(amount, clean(amount))
        assertEquals(amount, clean(amount, *FloatArray(7) { it * .26f }))
        assertEquals(amount, clean(amount, *clock.also { it[4] = Float.NaN }))
    }

    @Test fun sustainedFrameSaturationKeepsEmphasisAndSpacedRepetitions() {
        val text = "好".repeat(14) + "哈真的真的太太好笑了"
        assertEquals("好好好哈真的真的太太好笑了", clean(text,
            .32f,.44f,.68f,.72f,.76f,.80f,.84f,.88f,.92f,1f,1.04f,1.08f,1.12f,1.16f,
            1.20f,1.36f,1.56f,1.84f,2.08f,2.20f,2.28f,2.48f,2.72f,2.84f))
        for (s in listOf("哈哈哈", "哈哈哈哈哈", "幺幺幺幺幺幺", "一一一一一一一")) {
            assertEquals(s, clean(s, *FloatArray(s.length) { it * .04f }))
        }
        val laugh = "哈".repeat(8)
        assertEquals(laugh, clean(laugh, *FloatArray(8) { it * .16f }))
        assertEquals(laugh, clean(laugh))
        assertEquals("哈哈哈", clean(laugh, *FloatArray(8) { it * .04f }))
    }

    @Test fun emphaticTriplesAreNotTimingGlitches() {
        for (text in listOf("不不不", "对对对", "走走走", "来来来")) {
            assertEquals(text, clean(text, .01f, .04f, .08f))
        }
    }

    @Test fun sentencePieceMarkersDoNotBreakTimingAlignment() {
        val text = "正在正在语音转文字"
        val tokens = text.map { "▁$it" }.toTypedArray()
        val times = floatArrayOf(0f, .04f, .32f, .64f, .92f, 1.12f, 1.32f, 1.48f, 1.84f)
        assertEquals("正在语音转文字。", VoiceRepeatGuard.clean("$text。", tokens, times))
    }

    private fun clean(s: String, vararg times: Float) =
        VoiceRepeatGuard.clean(s, Array(s.length) { s[it].toString() }, times)

    @Test fun threeSpeechRatesWithMeasuredFrameTimes() {
        assertEquals("正在语音转文字停顿后自动", clean("正在语音转文字停停停停顿顿后后自动",
            0.32f, 0.8f, 1.28f, 1.4f, 1.64f, 1.96f, 2.28f, 2.48f, 2.56f, 2.6f, 2.64f, 2.76f, 2.8f, 2.84f, 3.04f, 3.36f, 3.48f))
        assertEquals("正在语音转文字停顿后自动", clean("正在正在语音转文字停停停顿顿后后自动",
            0.0f, 0.04f, 0.32f, 0.64f, 0.92f, 1.12f, 1.32f, 1.48f, 1.84f, 2.0f, 2.04f, 2.08f, 2.2f, 2.24f, 2.44f, 2.48f, 2.68f, 2.84f))
        assertEquals("正在语音转文字停顿后自动", clean("正在语音转文字停停停停顿顿后自动",
            0.0f, 0.36f, 0.64f, 0.8f, 0.96f, 1.08f, 1.28f, 1.4f, 1.44f, 1.48f, 1.56f, 1.6f, 1.64f, 1.8f, 2.04f, 2.52f))
        assertEquals("清清楚楚", clean("清清楚楚", .1f, .14f, .3f, .34f))
    }

    @Test fun denseDecoderBurstWithoutClocks() {
        assertEquals("正在语音转文字停顿后自动。", clean("正正正正在语音转转文字停停停停顿顿后后自动动。"))
    }

    @Test fun duplicateFramesAndRealPauses() {
        assertEquals("正在", clean("正正正在", 0f, .02f, .04f, .25f))
        assertEquals("正正好", clean("正正好", 0f, .22f, .55f))
        assertEquals("清清楚楚", clean("清清楚楚", 0f, .04f, .18f, .22f))
        assertEquals("慢慢来", clean("慢慢来", 0f, .04f, .2f))
    }

    @Test fun preserveMeaningAndUncertainAlignment() {
        for (s in listOf("哈哈哈，看看，妈妈谢谢你", "干干净净，清清楚楚", "111零零一", "bookkeeper", "停停停停", "正正方方")) {
            assertEquals(s, clean(s))
            assertEquals(s, clean(s, *FloatArray(s.length)))
        }
        assertEquals("转转看", clean("转转看", .2f, .1f, .5f))
        assertEquals("转转看", VoiceRepeatGuard.clean("转转看", arrayOf("转转", "看"), floatArrayOf(0f,.02f)))
    }
    @Test fun duplicateOpeningWithoutAnotherStutterAndTrailingPunctuation() {
        assertEquals("正在语音转文字", clean("正在正在语音转文字",
            0f, .04f, .32f, .64f, .92f, 1.12f, 1.32f, 1.48f, 1.84f))
        assertEquals("正在。", VoiceRepeatGuard.clean("正正在。", arrayOf("正", "正", "在"),
            floatArrayOf(.1f, .14f, .32f)))
        assertEquals("研究研究方案", clean("研究研究方案", .2f, .5f, .7f, .9f, 1.1f, 1.4f))
    }

    @Test fun punctuationBetweenTimedTokens() {
        val tokens = arrayOf("好", "正", "正", "在", "写")
        val times = floatArrayOf(.1f, .32f, .36f, .6f, .8f)
        assertEquals("好，正在写。", VoiceRepeatGuard.clean("好，正正在写。", tokens, times))
        assertEquals("好，正正在讲。", VoiceRepeatGuard.clean("好，正正在讲。", tokens, times))
        assertEquals("真的真的很棒", clean("真的真的很棒", 0f, .04f, .3f, .46f, .68f, .92f))
    }

    @Test fun localizeUntimedBurst() {
        assertEquals("A1，正在语音转文字停顿后自动说清清楚楚。停停停！",
            clean("A1，正正正正在语音转转文字停停停停顿顿后后自动动说清清楚楚。停停停！"))
    }

    @Test fun untimedBurstInLongSentenceKeepsDistantRepeats() {
        val head = "先和大家聊聊今天这个问题然后我打开手机看了一下"
        val tail = "现在我可以继续说下去了大家也可以仔细读读这个说明"
        assertEquals(head + "正在语音转文字停顿后自动" + tail,
            clean(head + "正正正正在语音转转文字停停停停顿顿后后自动动" + tail))
        val intentional = "对对对就是这个意思不不不你先把事情说清清楚楚"
        assertEquals(intentional, clean(intentional))
    }
}
