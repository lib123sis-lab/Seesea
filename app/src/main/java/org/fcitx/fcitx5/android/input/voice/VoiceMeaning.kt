// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Automatic corrections must preserve protected spans in their original order. */
internal object VoiceMeaning {
    private val protected = Regex(
        """(?:https?://|www\.)[^\s，。！？]+|[\w.+-]+@[\w.-]+\.\w+|[+\-−]?\d+(?:[.:/\-]\d+)*%?|""" +
        """[零〇一二两三四五六七八九十百千万亿点负]+|没有|不是|不能|不|没|无|未|别|勿|禁止|不要|""" +
        """今天|明天|昨天|后天|上午|下午|晚上|之前|之后|零下|公里|公斤|厘米|毫升|小时|分钟|秒|度|元|""" +
        """[a-zA-Z]+(?:[ \t]+[a-zA-Z]+)*"""
    )
    private fun signature(value: String) = protected.findAll(value).map {
        it.value.filterNot(Char::isWhitespace).lowercase()
    }.toList()

    fun safe(raw: String, edited: String): String {
        if (raw == edited) return raw
        return if (edited.isNotBlank() && signature(raw) == signature(edited)) edited else raw
    }

    fun nearTerm(source: String, target: String): Boolean {
        if (source.length != target.length || source.length !in 3..8) return false
        if (source.indices.count { source[it] != target[it] } != 1) return false
        // Never convert ordinary three-character fragments without an explicit reviewed alias.
        return if (source.length == 3) (source to target) in shortAliases else true
    }

    val names = setOf("飞拉达", "沃集鲜", "湖一师", "查理九世", "茉莉奶白")

    private val shortAliases = setOf("飞啦达" to "飞拉达", "飞拉答" to "飞拉达",
        "沃集仙" to "沃集鲜", "湖一诗" to "湖一师")

    fun hotwords(terms: List<String>): List<String> =
        (sequenceOf("Seesea", "Qwen", "GitHub") + terms.asSequence())
            .filter { word -> word.any { it in 'a'..'z' || it in 'A'..'Z' } }
            .distinctBy { it.lowercase() }.take(128).toList()
}
