/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * G73: the 48–56dp left column is a *key-map* column, not a second candidate strip.
 *
 * 真机反馈里左栏出现了 `17/17`（typed/max 计数行，被读成页码）和 `找到工…`（整句候选被
 * 48dp 宽度截断）两类条目。两者都不是用户按下的键所对应的读音/字面提示，所以统一在这一层
 * 过滤：任何要进左栏的文本先过 [accepts]，[sanitize] 用于 [NineKeySideColumn.showInitialsHints]，
 * [activeWord] 用于把高亮切分行换成整词时的标签校验，[counterText] 用于 typed/max 计数行。
 *
 * 纯 Kotlin object，不依赖 Android，JVM 单测直接覆盖。
 */
internal object NineKeySideColumnPolicy {

    /** 普通标签限制为四个字符，拉丁音节另用自适应字号。 */
    const val MAX_ITEM_CHARS = 4

    /**
     * 过滤要进左栏的提示条目，保持原顺序。
     *
     * @param currentSentence 候选条当前的整句首候选；与某项完全相同说明它是候选而不是按键映射。
     */
    fun sanitize(
        items: List<NineKeySideSegmentation>,
        currentSentence: String? = null,
    ): List<NineKeySideSegmentation> {
        if (items.isEmpty()) return emptyList()
        return items.filter { accepts(it.text, currentSentence) }
    }

    /**
     * 左栏可显示文本的统一判定：
     * - 空白不显示；
     * - 含 `/` 的 `17/17` 这类计数/页码不显示；
     * - 纯数字（`17`、`123`）不是按键映射；
     * - 超过 [MAX_ITEM_CHARS] 会被截断，不显示；
     * - 与当前整句候选相同的是候选内容，不显示。
     */
    fun accepts(text: String, currentSentence: String? = null): Boolean {
        val value = text.trim()
        if (value.isEmpty()) return false
        if ('/' in value) return false
        if (value.length > MAX_ITEM_CHARS && (value.length > 6 || value.any { it !in 'a'..'z' })) return false
        if (value.all { it.isDigit() }) return false
        val sentence = currentSentence?.trim()
        if (!sentence.isNullOrEmpty() && value == sentence) return false
        return true
    }

    /**
     * 切分行高亮时用整词替换拼音拼写的旧行为（无语、喜欢…）。整句候选（候选条第一条）
     * 不再进入左栏；过长的词同样丢弃，让该行保留拼音切分。
     */
    fun activeWord(word: String?, wholeSentence: String?): String? {
        val value = word?.trim() ?: return null
        if (!accepts(value, wholeSentence)) return null
        // 沿用旧门槛：至少两个汉字才算「整词」，纯字母读音不替换拼写。
        if (value.length < 2 || value.none { it in '\u4e00'..'\u9fff' }) return null
        return value
    }

    /** typed/max 计数行（`17/17`）的文本；按 [accepts] 判定，含 `/` 时返回 null。 */
    fun counterText(typed: Int, longest: Int): String? {
        if (typed <= 0 || longest <= 0) return null
        return "$typed/$longest".takeIf { accepts(it) }
    }

    /**
     * 左栏顶部「我按的是哪几个键」的提示（`gai`、`xs`）。纯小写字母、只接受 [maxLetters] 以内，
     * 不含数字与标点；不满足就当没有，不硬凑。
     */
    fun literalHint(text: String?, maxLetters: Int = 12): String? {
        val value = text?.trim() ?: return null
        if (value.isEmpty() || value.length > maxLetters) return null
        if (value.any { it !in 'a'..'z' }) return null
        return value
    }
}
