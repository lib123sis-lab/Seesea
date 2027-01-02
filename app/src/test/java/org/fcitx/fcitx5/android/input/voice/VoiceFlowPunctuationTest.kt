// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceFlowPunctuationTest {
    private fun checkLine(expected: String, input: String = expected.filterNot { it in "。，“”？" }) {
        val actual = VoiceRulePunctuator.finish("zh", input)
        assertEquals(input, expected, actual)
        assertEquals("second pass", actual, VoiceRulePunctuator.finish("zh", actual))
    }

    @Test fun distinguishesDirectAddressFromAnObjectOrTime() {
        checkLine("张老师，您有时间吗？")
        checkLine("小王，请帮我留个座位。")
        checkLine("周日你有时间吗？")
        checkLine("通知小王请把行李带上。")
        checkLine("我已经告诉你有几个人了。")
        checkLine("明晚去图书馆，你方便吗？")
        checkLine("学校门口见面吗？车票买好了吗？")
        checkLine("他们走了。你呢？", "他们走了   你呢")
    }

    @Test fun asksForEvidenceBeforeQuotingOrSplittingParallelActions() {
        checkLine("“还有别的选择吗？”医生问道。")
        checkLine("医生说最近要注意休息。")
        checkLine("他问你什么时候回来。")
        checkLine("先去药店，再去超市，最后回办公室。")
        checkLine("咱们先用Kotlin跑测试，再用Java复查。")
        checkLine("小刘负责订票，小余负责签到。")
        checkLine("我负责通知负责签到的同事。")
        checkLine("先去了解最后一次报名的情况。")
    }

    @Test fun separatesCompletedEventsAndKeepsDurationsWhole() {
        checkLine("合同我已经核对完了。收据还需要检查。")
        checkLine("哥哥寄出了包裹。三周后，我拿到了回执。")
        checkLine("过了今天还要继续开会。")
        checkLine("他看了两小时后就回家了。")
        checkLine("关于近期的项目调整，我已经请大家核对过了。我们准备明天提交一份新的计划。还有一件事要说明。")
        checkLine("这份材料需要另外准备。")
        checkLine("先去大厅报到，不必在走廊等候。")
        checkLine("他先去过不用在前台登记的酒店。")
        checkLine("她寄出了信件。十二天后，小张收到了答复。")
    }

    @Test fun preservesDecimalsAddressesCommandsAndExistingMarks() {
        checkLine("每袋重2.75公斤，总价为135元。")
        checkLine("小陈，请把速度设为1.25，其余选项保持原样。")
        checkLine("版本号为1.4.0。")
        checkLine("请访问https://demo.net/music/v1.2看看。")
        checkLine("他问“先去药店再去超市吗？”", "他问“先去药店再去超市吗？”")
        checkLine("先去药店。再去超市。", "先去药店句号再去超市")
        checkLine("先去药店；再去超市。", "先去药店；再去超市")
    }
}
