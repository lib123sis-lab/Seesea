// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.fcitx.fcitx5.android.data.translation.HyDocument
import org.junit.Assert.*
import org.junit.Test

class DictationBatchTest {
    @Test fun contextOnlyForOneUtteranceWithKnownOriginal() {
        fun planned(original: String, text: String = original, forward: Boolean = true) =
            DictationBatch.dictation(HyDocument.parts(text, 0), forward, original, text)[0]
        for (text in listOf("请预留24套。", "9:35集合。", "总共1.6公里。", "改在12月20日。")) {
            val group = requireNotNull(planned(text))
            assertTrue(group.wholeUtterance)
            assertEquals(text, group.text)
            assertEquals(HyDocument.parts(text, 0).size, group.end)
        }
        assertNotNull(planned("移交鲁博士。", "Send to Dr. Lu.", false))
        assertNotNull(planned("开会时间是八点。", "The meeting is at 8 a.m.", false))
        assertNull(planned("请通知June。", "Notify June at 7 a.m.", false))
        assertNull(planned("", "Notify June at 7 a.m.", false))
        assertNull(planned("请通知June带24套。"))
    }

    private fun group(text: String, en: Boolean = true) =
        DictationBatch.eligible(text, HyDocument.parts(text, 0), en)

    @Test fun onlyGroupsShortConsecutiveSpokenSentences() {
        assertTrue(group("我到家了。你在哪里？"))
        assertTrue(group("I am home. Where are you?", false))
        for (text in listOf("我们出发吧。", "快点！还没到", "电话是123。请记住。",
            "主页 https://seesea.example。请核对。", "请打开 APP。不要登录。", "第一。\n第二。",
            "请确认。请签字。请寄出。请回复。谢谢。", "甲。乙。 " + "乙".repeat(161))) {
            assertFalse(text, group(text))
        }
        for (text in listOf("Next.  Please.", "Open it. 请确认。", "Wait.\nCall me.", "Pass A-126. Go."))
            assertFalse(text, group(text, false))
    }

    @Test fun checksAllSentenceBoundariesBeforeAccepting() {
        val source = "我到家了。你在哪里？"
        assertTrue(DictationBatch.complete(source, "I am home. Where are you?"))
        assertTrue(DictationBatch.complete("I am home. Where are you?", source))
        for (bad in listOf("I am home!", "I am home. Where are you.", "I am home? Where are you.",
            "I am home. Where are you? Extra", "I am home. Where are you? I am here."))
            assertFalse(bad, DictationBatch.complete(source, bad))
    }

    @Test fun batchesCompleteRunsWithoutAbsorbingLiteralSpansOrPartialSentences() {
        fun check(text: String, en: Boolean, vararg expected: String) {
            val parts = HyDocument.parts(text, 0)
            val batches = DictationBatch.plan(parts, en)
            assertEquals(expected.toList(), batches.values.map { it.text })
            val restored = buildString {
                var at = 0
                while (at < parts.size) {
                    val batch = batches[at]
                    if (batch == null) append(parts[at++].text)
                    else { append(batch.text); at = batch.end }
                }
            }
            assertEquals(text, restored)
        }
        check("走吧。等我！\n今晚很冷。带上外套。", true, "走吧。等我！", "今晚很冷。带上外套。")
        check("Go. Wait!\nIt's cold. Take a coat.", false, "Go. Wait!", "It's cold. Take a coat.")
        check("上班。开会。午休。下班。回家。做饭。", true, "上班。开会。午休。下班。", "回家。做饭。")
        check("保存到 /home/shared/a.txt 后重启。别关机。", true)
        check("请在3点见面。你有空吗？", true)
        check("保存到 /home/shared/a.txt 后重启。别关机。要等一会。", true, "别关机。要等一会。")
        check("At 3 pm. Are you free?", false)
        check("请打开 APP。别登录。", true)
        check("请看。\n谢谢。", true)
    }
}
