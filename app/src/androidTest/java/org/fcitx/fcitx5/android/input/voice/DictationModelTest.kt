// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.translation.HyNative
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.data.translation.HyRewrite
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class DictationModelTest {
    @Test fun preserveFactsInOfflineDrafts() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("hy_smoke") == "1")
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val samples = listOf(
            "那个，麻烦你把文件发给王老师，不要发给李老师。" to listOf("王老师", "不要", "李老师"),
            "嗯，我们下午三点半在杭州东站见面。" to listOf("三点半", "杭州东站"),
            "我个人觉得，这个包裹重三公斤。" to listOf("三公斤")
        )
        assets.openFd("translation/Hy-MT2-1.8B-1.25Bit.gguf").use { file ->
            try {
                for ((original, facts) in samples) {
                    val draft = DictationRewrite.clean(original)
                    val prompt = HyPrompt.speechDraft(draft, 2)
                    val raw = HyNative.translate(file.parcelFileDescriptor.fd, file.startOffset, prompt)
                    assertTrue(raw.isNotBlank())
                    val result = DictationRewrite.choose(original, draft, HyRewrite.checked(draft, raw))
                    android.util.Log.i("DraftFixture", "raw=$raw draft=$draft final=$result")
                    val normalized = result.replace("请勿", "不要")
                    var offset = 0
                    for (fact in facts) {
                        val pos = normalized.indexOf(fact, offset)
                        assertTrue(result, pos >= 0)
                        offset = pos + fact.length
                    }
                    if ("王老师" in original) {
                        assertTrue(result, Regex("不要").findAll(normalized).count() == 1)
                        if (raw == "麻烦您将文件转交给王老师，请勿将文件转交给李老师。")
                            org.junit.Assert.assertEquals(raw, result)
                    }
                }
            } finally {
                HyNative.release()
            }
        }
    }
}
