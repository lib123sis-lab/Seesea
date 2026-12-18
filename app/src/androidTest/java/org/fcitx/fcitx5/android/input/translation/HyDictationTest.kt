// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.input.voice.DictationRewrite
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Runs the shipped model with fixed text. Never opens a microphone or an InputConnection. */
class HyDictationTest {
    private data class Sample(val source: String, val style: Int, val required: List<String>)

    @Test fun spokenChineseThroughBundledModel() {
        val samples = listOf(
            Sample("我想，我想请你明天上午把报告发给我。", 1, listOf("明天", "上午", "报告", "给我")),
            Sample("如果明天不下雨，嗯，呃，我们先进行一个讨论。", 3, listOf("如果", "明天", "不", "讨论")),
            Sample("我因该会在下午三点到。", 2, listOf("应该", "下午", "三点")),
            Sample("麻烦你在发一遍，金额是￥300。", 2, listOf("再", "￥300")),
            Sample("通过这次培训，使我们学会了如何用手机录音。", 3, listOf("培训", "录音"))
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val replies = LinkedBlockingQueue<Pair<String?, Int>>()
        lateinit var client: TranslationClient
        instrumentation.runOnMainSync {
            client = TranslationClient(instrumentation.targetContext) { text, code -> replies.add(text to code) }
        }
        try {
            val failures = mutableListOf<String>()
            for ((index, sample) in samples.withIndex()) {
                val draft = DictationRewrite.clean(sample.source)
                assertTrue(DictationRewrite.shouldRun(sample.source, sample.style))
                assertTrue(DictationRewrite.needsModel(sample.source, draft, sample.style))
                instrumentation.runOnMainSync {
                    client.request(0, 0, draft, sample.style, dictation = true)
                }
                val (reply, code) = replies.poll(190, TimeUnit.SECONDS) ?: error("Sample $index timed out")
                val chosen = DictationRewrite.choose(sample.source, draft, reply)
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("stream", "sample=$index style=" + sample.style +
                        " draft=$draft checked=$reply chosen=$chosen error=$code\n")
                })
                if (code != 0 || reply.isNullOrBlank() || chosen == sample.source ||
                    sample.required.any { it !in chosen } || !DictationRewrite.safe(sample.source, chosen)) {
                    failures.add("sample=$index error=$code output=$chosen")
                }
            }
            assertTrue(failures.joinToString(), failures.isEmpty())
            assertTrue(replies.isEmpty())
        } finally {
            instrumentation.runOnMainSync { client.close() }
        }
    }
}
