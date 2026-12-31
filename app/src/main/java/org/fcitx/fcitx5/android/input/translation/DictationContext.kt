// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

/** Keep spoken quantities and abbreviated titles with their sentence. Only the
 * dictation panel has the original Chinese utterance to rule out mixed identifiers. */
internal object DictationContext {
    private val spoken = Regex("""[一-鿿0-9，。！？ ,.?!:]+""")
    private val english = Regex("""[a-zA-Z0-9 ,.'!?:]+""")
    private val number = Regex("""[+-]?[0-9]+(?:[.:,][0-9]+)*[%％]?""")
    private val quantity = Regex("""[0-9]+(?:[.:][0-9]+)* *(公里|千米|厘米|毫米|公斤|千克|毫升|分钟|小时|个月|[元角分吨克斤米升岁层楼箱袋套张台件份杯位人年月日号点秒次])""")
    private val abbreviation = Regex("""\b(?:Dr|Mr|Ms|Mrs|Prof|[ap]\.m)\.""", RegexOption.IGNORE_CASE)
    private val identifier = Regex("""[a-zA-Z][0-9]|[0-9](?!(?:st|nd|rd|th)\b)[a-zA-Z]|[a-zA-Z]{2,}\.[a-zA-Z]""")
    private val protectedSpan = Regex("编号|订单|尾号|号码|账号|帐号|密码|编码|验证码|证件|卡号|序列号|工号|手机号|电话|零下|负数|负\\s*[0-9]")
    private val stop = Regex("""[。！？!?]|\.(?= |$)""")
    private val clock = Regex("""[0-9]{1,2}:[0-9]{2}""")
    private val wrapper = Regex("""^(?:翻译|译成|译文|以下是翻译|中文翻译|中文译文|译为).{0,22}[:：]|\*\*[^*]+\*\*""")
    private val latin = Regex("[A-Za-z]+")
    private val instruction = Regex("翻译|译文|译成|译为|\\*\\*")

    fun holdPrefix(original: String, text: String): Boolean =
        !instruction.containsMatchIn(original) && (text.trimStart().startsWith("翻译") ||
            text.trimStart().startsWith("译文") || wrapper.containsMatchIn(text.trimStart()))

    fun extraText(original: String, text: String): Boolean =
        !instruction.containsMatchIn(original) && wrapper.containsMatchIn(text.trimStart())

    fun addedEnglish(original: String, text: String) =
        !latin.containsMatchIn(original) && latin.containsMatchIn(text)

    fun canGroup(original: String, text: String, forward: Boolean): Boolean {
        if (original.length !in 3..120 || text.length !in 3..160 || !spoken.matches(original) ||
            original.none { it in '一'..'鿿' } || protectedSpan.containsMatchIn(original) ||
            stop.containsMatchIn(original.dropLast(1))) return false
        // Bare digit sequences may be a code or account number. Only allow a
        // bounded quantity with a unit or a clock value from the Chinese source.
        if (number.findAll(original).any { m ->
                !clock.matches(m.value) && quantity.matchAt(original, m.range.first) == null
            }) return false
        if (forward) {
            if (text != original) return false
        } else {
            if (!english.matches(text) || identifier.containsMatchIn(text) ||
                stop.containsMatchIn(abbreviation.replace(text, "").dropLast(1))) return false
        }
        return (number.containsMatchIn(text) || !forward && abbreviation.containsMatchIn(text)) &&
            number.findAll(text).all { it.value.length <= 8 }
    }

    private fun amounts(text: String) = number.findAll(text).map { it.value }.toList()

    fun amountsChanged(original: String, value: String): Boolean {
        fun units(s: String) = quantity.findAll(s).map { it.value.replace(" ", "") }.toList()
        return amounts(original) != amounts(value) || units(original) != units(value)
    }

    /** The segmented fallback must not create a new protected identifier by
     * gluing English words to digits on either side of a literal quantity. */
    fun needsSpace(last: Char?, next: String, literal: Boolean): Boolean =
        last != null && if (literal) last.isLetter() && next.firstOrNull()?.isDigit() == true
        else last.isDigit() && next.firstOrNull()?.isLetter() == true

    fun complete(original: String, text: String, value: String, forward: Boolean): Boolean {
        if (amounts(text) != amounts(value) || ('?' in text || '？' in text) != ('?' in value || '？' in value)) return false
        if (forward) return !identifier.containsMatchIn(value) && value.none { it in '一'..'鿿' } &&
            !stop.containsMatchIn(abbreviation.replace(value, "").dropLast(1))
        if (value.none { it in '一'..'鿿' } || extraText(original, value) || identifier.containsMatchIn(value)) return false
        return !number.containsMatchIn(original) || !amountsChanged(original, value)
    }
}
