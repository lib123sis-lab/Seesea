/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull

/**
 * 读音形状校验：一个候选词只允许在「它的读音数字串」和用户敲的数字串对得上时出现。
 *
 * 为什么需要它：`t9-index` 的键是**首字母**码，不是音节码。`274552` 这一格既有正常的简拼词
 * （长水国际机场 = csgjjc），也有 `不是很理解啊`（bshlja）——六个字的词被六个数字键命中。
 * 用户敲 `bu shi hen li jie`（2874443654543）时，任何一条「键等于当前数字串」的查表都会把
 * 这种比读音多出一两个字的词带进来，于是候选条首位出现「不是很理解啊」。
 *
 * 校验规则（按读音而不是字数）：
 *  - 完整音节码（`bu'shi'hen'li'jie` → 2874443654543）等于 [digits] → 放行；
 *  - 首字母码（`b's'h'l'j'j` → 274552）等于 [digits] → 放行（简拼表就是按它建的）；
 *  - 前缀查表时允许上面两者以 [digits] 开头（`97` → 战双帕弥什）；
 *  - 对不上 → 拒绝；
 *  - 读音查不到（生僻词、英文、emoji）→ 退回「字数 ≤ 数字数」，并记 `ninekey.reading.unknown`，
 *    既不因为词表缺读音就把候选全砍掉，也保留了原来那条防止「6 个字挤进 4 位码」的护栏。
 *
 * 纯函数，只依赖已加载的 [NineKeyFull] 读音列；不读 asset、不碰 Android 状态，可单测。
 */
internal object NineKeyReadingShape {

    /** DebugBus 上的诊断 tag。 */
    const val TAG = "ninekey.reading"

    /**
     * 前缀补全「停在音节边界就别再补一个整音节」只在**已经敲完 3 个以上音节**时生效：
     * `nih`(644) / `woxiang`(9694264) 这类短串仍按老规矩给词补全，`bushihenlijie`(13 位、5 个音节)
     * 这种整句串才做边界检查——否则候选条会把比读音多一个字的词顶到第一位。
     */
    private const val BOUNDARY_COMPLETION_MIN_SYLLABLES = 3

    /**
     * 简拼伪词只在「整串本身也能读成全拼音」时才需要让位：`42622` 是 `hao'ba`（好吧）的全拼码，
     * 同一格里的 `还不明白吧`（hbmbb，5 字 5 位）只是首字母码，会让用户真正想打的整词沉到后面。
     * 四位以内的短串（`62` → 牛逼、`kym` → 可以吗）不在此列：短串的简拼本来就是主要用法。
     */
    private const val MIN_FULL_RUN_DIGITS = 5

    /** 一次校验的结论；[REJECT] 是唯一会丢候选的结果。 */
    enum class Verdict {
        /** 完整音节码与数字串一致。 */
        EXACT,

        /** 首字母码与数字串一致（简拼表命中）。 */
        INITIALS,

        /** 读音码以数字串开头（只在前缀查表时允许）。 */
        EXTENDS,

        /** 词表没有这个词的读音，按字数退化判断。 */
        UNKNOWN,

        /** 两个码都对不上：这个词不可能读成用户敲的那串。 */
        REJECT,
    }

    /** 未知读音只报一次诊断，避免每个按键把 DebugBus 刷满。 */
    private val reportedUnknown = HashSet<String>(64)

    /** 完整音节的数字码；读音未知返回 null。 */
    fun fullDigits(word: String, full: NineKeyFull?): String? =
        pinyinOf(word, full)?.let { pinyin ->
            NineKeyCandidateRules.encodeDigits(pinyin.replace("'", ""))
        }?.takeIf { it.isNotEmpty() }

    /** 每个音节首字母的数字码（`你好` → `nh` → 64）；读音未知返回 null。 */
    fun initialsDigits(word: String, full: NineKeyFull?): String? =
        pinyinOf(word, full)?.let { pinyin ->
            NineKeyCandidateRules.encodeDigits(initialsOf(pinyin))
        }?.takeIf { it.isNotEmpty() }

    /**
     * 这个词能不能出现在 [digits] 这一格。
     *
     * @param prefix true 表示这是一次前缀查表（允许词的读音比 [digits] 更长）
     */
    fun check(word: String, digits: String, full: NineKeyFull?, prefix: Boolean = false): Verdict {
        if (word.isEmpty() || digits.isEmpty()) return Verdict.REJECT
        val fullCode = fullDigits(word, full)
        val initialsCode = initialsDigits(word, full)
        if (fullCode == null && initialsCode == null) {
            reportUnknown(word, digits)
            val chars = word.codePointLength()
            // 读音查不到就没法判形状，只能按「键的形状」兜底：
            // - t9-index 的键是「一字一码」的简拼码，所以整段命中时字数必须等于数字数
            //   （`274552` -> 不是很理解啊 是合法的；同一个词挂在 13 位整句串下就不合法）。
            // - 前缀查表本来就允许词继续变长（用户可能还没敲完简拼），放宽到「字数 ≥ 数字数」。
            // - 非汉字（英文/符号）沿用原来的「字数 ≤ 数字数」。
            if (hasHan(word)) {
                if (prefix) return if (chars >= digits.length) Verdict.UNKNOWN else Verdict.REJECT
                // 缩写键伪词：整串同时是一个全拼词条（`42622` = hao'ba）时，字数超过全拼码能容纳的
                // 音节数（每音节至少 2 位）的词只可能是首字母简拼命中，让它顶掉整词就是 bug。
                if (digits.length >= MIN_FULL_RUN_DIGITS &&
                    chars * 2 > digits.length &&
                    full?.hasKey(digits) == true
                ) {
                    return Verdict.REJECT
                }
                return if (chars == digits.length) Verdict.UNKNOWN else Verdict.REJECT
            }
            if (prefix) return Verdict.UNKNOWN
            return if (chars <= digits.length) Verdict.UNKNOWN else Verdict.REJECT
        }
        if (fullCode == digits || initialsCode == digits) {
            return if (fullCode == digits) Verdict.EXACT else Verdict.INITIALS
        }
        if (prefix && (fullCode?.startsWith(digits) == true || initialsCode?.startsWith(digits) == true)) {
            if (rejectsBoundaryCompletion(pinyinOf(word, full), digits)) return Verdict.REJECT
            return Verdict.EXTENDS
        }
        return Verdict.REJECT
    }

    /** 精确查表用：只接受「读音码恰好等于数字串」的词。 */
    fun allowsExact(word: String, digits: String, full: NineKeyFull?): Boolean =
        check(word, digits, full, prefix = false) != Verdict.REJECT

    /** 前缀查表用：读音码等于或以数字串开头都算对得上。 */
    fun allowsPrefix(word: String, digits: String, full: NineKeyFull?): Boolean =
        check(word, digits, full, prefix = true) != Verdict.REJECT

    /** 原地过滤精确查表的结果，保持词表顺序。 */
    fun keepExact(words: MutableList<String>, digits: String, full: NineKeyFull?) {
        if (words.isEmpty()) return
        words.removeAll { !allowsExact(it, digits, full) }
    }

    /** 原地过滤前缀查表的结果，保持词表顺序。 */
    fun keepPrefix(words: MutableList<String>, digits: String, full: NineKeyFull?) {
        if (words.isEmpty()) return
        words.removeAll { !allowsPrefix(it, digits, full) }
    }

    /** 单测用：清掉「未知读音已报告」的去重表。 */
    fun resetDiagnosticsForTesting() {
        synchronized(reportedUnknown) { reportedUnknown.clear() }
    }

    private fun pinyinOf(word: String, full: NineKeyFull?): String? {
        if (full == null) return null
        if (!word.any { it.isHan() }) return null
        return runCatching { full.pinyinOf(word) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun initialsOf(pinyin: String): String = buildString(pinyin.length / 2) {
        for (syllable in pinyin.split('\'')) {
            val first = syllable.firstOrNull { it in 'a'..'z' || it in 'A'..'Z' } ?: continue
            append(first)
        }
    }

    private fun reportUnknown(word: String, digits: String) {
        val key = "$digits|$word"
        val fresh = synchronized(reportedUnknown) {
            if (reportedUnknown.size > 256) reportedUnknown.clear()
            reportedUnknown.add(key)
        }
        if (!fresh) return
        DebugBus.record(
            DebugBus.Level.DEBUG,
            TAG,
            "ninekey.reading.unknown word=${word.take(16)} digits=${digits.take(16)}"
        )
    }

    /** 已知读音时的前缀判断（[NineKeyFull.appendPrefix] 直接用，避免重复查表）。 */
    fun allowsPrefixReading(word: String, digits: String, pinyin: String): Boolean {
        if (word.isEmpty() || digits.isEmpty() || pinyin.isEmpty()) return false
        val fullCode = NineKeyCandidateRules.encodeDigits(pinyin.replace("'", ""))
        if (fullCode == digits) return true
        // 键已经前缀命中，但读音列的码对不上（简拼键、合成测试表、个别脏数据）：以键为准放行，
        // 只有当读音码确实以输入开头时才有资格谈「边界补全」。
        if (!fullCode.startsWith(digits)) return true
        return !rejectsBoundaryCompletion(pinyin, digits)
    }

    /**
     * 数字串正好停在音节边界、已经敲完 ≥ [BOUNDARY_COMPLETION_MIN_SYLLABLES] 个音节，
     * 而词还要多出一整个音节时，这种「前缀补全」其实是拿来凑句子的，拒掉。
     */
    private fun rejectsBoundaryCompletion(pinyin: String?, digits: String): Boolean {
        if (pinyin.isNullOrEmpty()) return false
        var consumed = 0
        var syllables = 0
        for (syllable in pinyin.split('\'')) {
            val code = NineKeyCandidateRules.encodeDigits(syllable)
            if (code.isEmpty()) continue
            if (consumed + code.length > digits.length) return false
            consumed += code.length
            syllables++
            if (consumed == digits.length) {
                return syllables >= BOUNDARY_COMPLETION_MIN_SYLLABLES
            }
        }
        return false
    }

    private fun Char.isHan(): Boolean = this in '\u4e00'..'\u9fff'

    private fun hasHan(text: String): Boolean = text.any { it.isHan() }

    private fun String.codePointLength(): Int {
        var count = 0
        var index = 0
        while (index < length) {
            index += Character.charCount(codePointAt(index))
            count++
        }
        return count
    }
}
