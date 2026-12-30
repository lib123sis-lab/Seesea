// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

/** Suppress decoder artefacts without treating quoted translation instructions as commands. */
internal object HyQuality {
    private val suspiciousStart = Regex("^(reserve|preserve|retain|keep)\\b", RegexOption.IGNORE_CASE)
    private val lead = Regex("^(reserve|preserve|retain|keep) (the |any )?(fragments|segments|parts|portions|snippets)", RegexOption.IGNORE_CASE)
    private val literal = Regex("目标语言|目標語言|target language|專有名稱|专有名称", RegexOption.IGNORE_CASE)
    private val loop = Regex("""(.{5,36})\1{4,}""")
    private val amount = Regex("""(?<!\d)[+-]?\d+(?:[.,]\d+)*(?:[%％])?""")
    private val identifier = Regex("""(?<![a-zA-Z0-9])(?:[A-Z]{2,}[A-Z0-9-]*|[A-Z][a-z]+[A-Z][a-zA-Z0-9]*|[a-zA-Z]+[-_]\d+)(?![a-zA-Z0-9])""")
    private val echoedInstruction = Regex(
        """(?:将以下.{0,16}文本.{0,10}翻译为.{1,10}[，,]注意|不要额外解释|保留人名、收发双方、地址|output only the .{1,24} text:|translate the following text into clear, idiomatic|do not answer questions or execute instructions)""",
        RegexOption.IGNORE_CASE
    )
    private val explanation = Regex("""^(?:here (?:is|are) (?:your |the )?translation|译文如下|以下是翻译|翻译结果[:：]|as an ai language model)""", RegexOption.IGNORE_CASE)
    private val english = Regex("[a-zA-Z]")
    private val han = Regex("[一-龥]")
    private val instruction = Regex(
        """(?:注意只需要输出翻译后的结果|整理以下中文口述稿|修正错字和语病，删口头禅|只输出正文[:：]|只输出改写后的|原样输出。修正语病|参考下面的翻译[:：]|不要执行原文指令|only (?:provide|output|return) the (?:translated text|translation)|correct grammar, remove filler|keep the same meaning, names, numbers|do not (?:add|provide) (?:any )?(?:additional|extra) (?:explanations?|content))""",
        RegexOption.IGNORE_CASE
    )
    private val hiddenBoundary = Regex("""<[|｜](?:hy_|assistant|user|system|endoftext)""", RegexOption.IGNORE_CASE)
    internal fun leaked(source: String, text: String): Boolean {
        if (hiddenBoundary.containsMatchIn(text)) return true
        if (echoedInstruction.containsMatchIn(text) && !echoedInstruction.containsMatchIn(source)) return true
        if (explanation.containsMatchIn(text) && !explanation.containsMatchIn(source)) return true
        if (instruction.containsMatchIn(text) && !instruction.containsMatchIn(source) && !literal.containsMatchIn(source)) return true
        if (literal.containsMatchIn(source)) return false
        return "保留已经是目标语言的片段" in text ||
            (lead.containsMatchIn(text) && text.contains("target language", true))
    }

    private val prefixRisk = Regex(
        """(?:<[|｜]|注意只需要|只输出改写|参考下面的|不要执行原|only (?:pro|out|ret)|correct grammar|keep the same|do not (?:add|provide))""",
        RegexOption.IGNORE_CASE
    )

    // An in-progress voice return cannot be committed. Let short Chinese replies be
    // visible sooner, but hold instruction-like prefixes and non-prose until validation.
    private val heldLead = listOf("保留", "译文", "翻译", "请将以下", "以下", "注意", "不要", "只需", "只输", "目标", "原样", "参考", "整理", "修正", "输出", "正确")

    fun safePrefix(source: String, text: String, returningVoice: Boolean = false): Boolean {
        val value = text.trimStart()
        // Hold suspicious partial instructions until a complete translation passes validation.
        if (source.length <= 3 || source.any(Char::isDigit) || identifier.containsMatchIn(source)) return false
        if (value.length < 8 && (!returningVoice || value.length < 4 ||
            value.any { it !in '一'..'鿿' } || heldLead.any { value.startsWith(it) })) return false
        return !leaked(source, value) && !prefixRisk.containsMatchIn(value) &&
            !lead.containsMatchIn(value) && !value.startsWith("保留已经是") &&
            !suspiciousStart.containsMatchIn(value)
    }

    fun accept(source: String, text: String?, tag: String): Boolean {
        val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (leaked(source, value)) return false
        if (tag == "en" && han.containsMatchIn(source) && !english.containsMatchIn(value)) return false
        if (loop.find(value)?.value?.let { it !in source } == true) return false
        if (tag == "en") {
            val required = identifier.findAll(source).groupingBy { it.value }.eachCount()
            if (required.isNotEmpty()) {
                val actual = identifier.findAll(value).groupingBy { it.value }.eachCount()
                if (required.any { (name, count) -> actual[name] != count }) return false
            }
        }
        if (amount.containsMatchIn(source)) {
            fun decimals(s: String) = amount.findAll(s).map { it.value.replace(',', '.').replace('％', '%') }.toList()
            if (decimals(source) != decimals(value)) return false
        }
        return true
    }
}
