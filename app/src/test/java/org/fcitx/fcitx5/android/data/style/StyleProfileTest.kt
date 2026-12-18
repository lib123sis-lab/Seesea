/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.style

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StyleProfileTest {

    private fun learned(vararg words: String): StyleProfile {
        var profile = StyleProfile()
        repeat(3) { words.forEach { profile = profile.learn(it, alpha = 0.5) } }
        return profile
    }

    @Test
    fun `empty profile never moves the ranking`() {
        val profile = StyleProfile()
        assertTrue(profile.isEmpty)
        assertEquals(0.0, profile.bonus("你好"), 0.0)
        assertEquals(0.0, profile.bonus("hello"), 0.0)
    }

    @Test
    fun `learns the length the user actually commits`() {
        val profile = learned("今天天气", "晚上吃啥", "项目进度", "明天开会")
        assertEquals(12, profile.samples)
        assertTrue("avg=${profile.avgLength}", profile.avgLength in 3.0..5.0)
        val near = profile.bonus("今天天气")
        val far = profile.bonus("这是一个非常长的句子用来测试长度权重")
        assertTrue("near=$near far=$far", near > far)
    }

    @Test
    fun `latin habit lifts latin candidates`() {
        val profile = learned("ok", "fix", "build", "test", "ok")
        assertTrue(profile.latinRatio > 0.8)
        val latin = profile.bonus("commit")
        val hanzi = profile.bonus("提交")
        assertTrue("latin=$latin hanzi=$hanzi", latin > hanzi)
    }

    @Test
    fun `punctuation habit suppresses punctuation when it is rare`() {
        val profile = learned("你好", "谢谢", "好的", "收到")
        assertTrue(profile.punctRatio < 0.05)
        assertTrue(profile.bonus("，") < 0.0)
    }

    @Test
    fun `bonus stays inside the documented bound`() {
        val profile = learned("你好", "hello", "，", "ok")
        for (word in listOf("你好", "hello", "，", "", "非常非常长的候选内容")) {
            val bonus = profile.bonus(word)
            assertTrue("word=$word bonus=$bonus", bonus in -StyleProfile.MAX_BONUS..StyleProfile.MAX_BONUS)
        }
    }

    @Test
    fun `encode and decode round trip`() {
        val profile = learned("你好", "hello")
        val restored = StyleProfile.decode(profile.encode())
        assertEquals(profile.samples, restored.samples)
        assertEquals(profile.avgLength, restored.avgLength, 0.0001)
        assertEquals(profile.latinRatio, restored.latinRatio, 0.0001)
        assertEquals(profile.punctRatio, restored.punctRatio, 0.0001)
    }

    @Test
    fun `garbage preference falls back to an empty profile`() {
        listOf(null, "", "x", "1|2", "a|b|c|d", "3|4.5|0.5").forEach { raw ->
            val profile = StyleProfile.decode(raw)
            assertEquals(raw, 0, profile.samples)
            assertFalse(!profile.isEmpty)
        }
    }
}
