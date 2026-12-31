// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class PhraseAlternativeTest {
    private val table = mapOf(
        "hua'ping" to listOf("花瓶", "画屏"), "da'sui'le" to listOf("打碎了"),
        "wo'men" to listOf("我们"), "ke'yi" to listOf("可以"), "jiao'fei" to listOf("教费", "交费"),
        "xue'shu" to listOf("学术"), "lun'wen" to listOf("论文", "轮纹")
    )
    private val pos = mapOf("花瓶" to "n", "画屏" to "n", "打" to "v", "可以" to "c",
        "教费" to "n", "交" to "v", "费" to "n")
    private fun offer(key: String, anchor: String, known: Set<String> = emptySet(),
                      freq: Map<String, Int> = emptyMap()) =
        PhraseAlternative.find(key.split(" "), anchor, { table[it].orEmpty() },
            { reading -> table[reading]?.singleOrNull { it in known } }, pos::get) { freq[it] ?: 0 }

    @Test fun oneSubstitutionKeepsTheOtherExactTokensAndRequiresAClearPreference() {
        val code = "hua ping da sui le"
        val freq = mapOf("花瓶" to 230, "画屏" to 100)
        assertEquals("花瓶打碎了", offer(code, "画屏打碎了", freq = freq))
        assertNull(offer(code, "花瓶打碎了", freq = freq))
        assertNull(offer(code, "画屏打碎了", freq = freq + ("画屏" to 230)))
        assertNull(offer(code, "画屏打水了", freq = freq))
        assertEquals("我们可以交费", offer("wo men ke yi jiao fei", "我们可以教费"))
        assertNull(offer("wo men ke yi jiao fei", "我们刻意教费"))
    }

    @Test fun anAmbiguousNewNameDoesNotDisplaceTheExistingWord() {
        val result = PhraseAlternative.find(listOf("xu", "ke", "wen", "jian"), "许可文件",
            { if (it == "xu'ke") listOf("许可", "徐克") else listOf("文件") },
            { if (it == "xu'ke") "徐克" else "文件" }, { null }, { 0 })
        assertNull(result)
    }

    @Test fun aSoleVerifiedStemCanUseADominantVerbAsItsPredicate() {
        fun pair(other: Int) = PhraseAlternative.find(listOf("tong", "shi", "yao", "qing"), "同事要请",
            { if (it == "tong'shi") listOf("同时", "同事") else listOf("要请", "邀请") },
            { if (it == "tong'shi") "同事" else null },
            { if (it == "同事") "n" else if (it == "邀请") "v" else null },
            { if (it == "邀请") 300 else other })
        assertEquals("同事邀请", pair(10))
        assertNull(pair(200))
    }

    @Test fun noAnchorRequiresUnambiguousWordsWithIndependentEvidence() {
        val code = "xue shu lun wen"
        assertEquals("学术论文", offer(code, "雪树", setOf("学术", "论文")))
        assertNull(offer(code, "雪树", setOf("学术")))
        assertEquals("学术论文", PhraseAlternative.find(code.split(" "), "雪树",
            { key -> table[key].orEmpty().take(1) },
            { key -> "学术".takeIf { key == "xue'shu" } },
            { w -> "n".takeIf { w == "论文" } }, { 0 }))
        assertNull(offer(code, "雪树", setOf("学术", "轮纹", "论文")))
    }
}
