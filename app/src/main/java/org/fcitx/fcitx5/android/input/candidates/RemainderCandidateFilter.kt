/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.bar.PreeditRemainder
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

/**
 * 26 键「剩余码」过滤：候选上屏后宿主里可能仍留着整串拼音（`候选shuchu`），引擎也还在按整串
 * 出词，于是下拉里会冒出「候选输出/候选数出」这类把已提交部分又吃一遍的整串词。这里用候选的
 * 读音与「最后一个汉字之后的字母串」对齐：拼音不以剩余码开头的候选直接丢掉。
 *
 * 只在拿得到读音时才过滤；一条都匹配不上时调用方保留原列表，避免空候选条。
 */
internal object RemainderCandidateFilter {

    /** Returns the candidates whose pinyin starts with [remainder]; never throws. */
    fun apply(texts: List<String>, remainder: String): List<String> {
        val query = normalize(remainder)
        if (query.isEmpty()) return texts
        val kept = ArrayList<String>(texts.size)
        for (text in texts) {
            val pinyin = pinyinOf(text) ?: continue
            if (pinyin.startsWith(query)) kept += text
        }
        return if (kept.isEmpty()) texts else kept
    }

    /** Pinyin of [text] without apostrophes/tones, or `null` when a character is unknown. */
    fun initialsMismatch(text: String, code: String): Boolean {
        if (text.length != code.length) return false
        val readings = HandwritingPinyin.readingMap()
        return text.indices.any { i -> readings[text[i]]?.firstOrNull()?.let { it != code[i] } == true }
    }

    fun pinyinOf(text: String): String? {
        if (text.isEmpty()) return null
        val lexicon = NineKeyLexicon.current()
        val full = lexicon?.full?.pinyinOf(text)
        if (!full.isNullOrEmpty()) {
            val normalized = normalize(full)
            if (normalized.isNotEmpty()) return normalized
        }
        val readings = HandwritingPinyin.readingMap()
        val out = StringBuilder(text.length * 4)
        for (ch in text) {
            val reading = readings[ch] ?: return null
            out.append(normalize(reading))
        }
        return if (out.isEmpty()) null else out.toString()
    }

    /** Keeps only a–z (tones are stripped first so `nǐ bù shì` compares as `nibushi`). */
    fun normalize(text: String): String {
        if (text.all { it in 'a'..'z' }) return text
        val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        return buildString(decomposed.length) {
            for (raw in decomposed) {
                if (Character.getType(raw) == Character.NON_SPACING_MARK.toInt()) continue
                val ch = raw.lowercaseChar()
                if (ch in 'a'..'z') append(ch)
            }
        }
    }

    /** Convenience: the remainder part of a mixed preedit such as `候选shuchu`. */
    fun remainderOf(preedit: String?): String =
        normalize(PreeditRemainder.afterLastHanzi(preedit.orEmpty()))
}
