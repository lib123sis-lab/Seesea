// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

/** No editor access. Literal spans never go through the decoder. */
internal object HyDocument {
    data class Part(val text: String, val literal: Boolean, val json: Boolean = false) {
        fun output(value: String): String = if (!json) value else value.replace("\\","\\\\")
            .replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r").replace("\t","\\t")
    }

    // Preserve absolute paths as a single span even when their segments contain
    // letters the model would otherwise translate. Quoted paths may contain spaces.
    private val path = """["'](?:[a-zA-Z]:[\\/]|/)[^"'\r\n]+["']|(?:[a-zA-Z]:[\\/]|(?<![a-zA-Z0-9:/])/(?=[a-zA-Z0-9_.-]+/))[^\s<>"'，。！？；]+"""
    private val token = Regex(path + """|(?i:https?)://[^\s<>"，。！？；]+|(?i:www)\.[^\s<>，。！？]+|(?<![a-zA-Z0-9_.+-])[a-zA-Z0-9_.+-]++@[\w.-]+\.[A-Za-z]{2,}|%[\d$]*[a-zA-Z]|\$\{[^}\n]+\}|\{\{?[\w.:-]+\}\}?|(?<![A-Za-z0-9_])(?=[a-zA-Z0-9_-]*\d)[a-zA-Z0-9]+(?:[._:/+-][a-zA-Z0-9]+)*+|[+-]?\d+(?:[.,:/-]\d+)*%?|\r?\n|[ \t]{2,}|[\x{1F000}-\x{1FAFF}][\uFE0F\u200D\x{1F000}-\x{1FAFF}]*""")
    private val markup = Regex("""(?s)```.*?```|`[^`\n]+`|<!--.*?-->|<[^<>]+>|&[#a-zA-Z0-9]+;|\]\([^\n)]*\)|\*\*|__|(?m)^[ \t]*(?:#{1,6}|[-*+>]) """)
    private val quoted = Regex(""""((?:\\.|[^"\\])*+)"\s*:?""")
    private val cuts = Regex("""[。！？!?；;]+|[.](?=\s|$)""")
    fun term(s: String): Pair<String,String>? {
        val p = s.split('=',limit=2).map { it.trim() }
        return if (p.size == 2 && p.all { it.length in 1..64 && !it.contains("<|") && !it.contains("<｜") }) p[0] to p[1] else null
    }

    // Preserve runs in distinctive target scripts. Shared scripts still require the model.
    fun alreadyTarget(text: String, tag: String, source: String? = null): Boolean {
        if (tag == "en" && source in setOf("zh", "zh-Hant", "yue", "ja", "ko") &&
            text.any(Char::isLetter) && text.all { !it.isLetter() || it in 'a'..'z' || it in 'A'..'Z' }) return true
        val script = when (tag) {
            "ko" -> Character.UnicodeScript.HANGUL
            "th" -> Character.UnicodeScript.THAI
            "he" -> Character.UnicodeScript.HEBREW
            "ta" -> Character.UnicodeScript.TAMIL
            "te" -> Character.UnicodeScript.TELUGU
            "bo" -> Character.UnicodeScript.TIBETAN
            "km" -> Character.UnicodeScript.KHMER
            "my" -> Character.UnicodeScript.MYANMAR
            "gu" -> Character.UnicodeScript.GUJARATI
            "bn" -> Character.UnicodeScript.BENGALI
            else -> return false
        }
        return text.any { it.isLetter() } && text.all { !it.isLetter() || Character.UnicodeScript.of(it.code) == script }
    }

    /** A hard split in Chinese must not concatenate two English words. Keep
     * explicit whitespace, markup, JSON boundaries and URL tokens untouched. */
    fun separator(previous: Part?, next: Part, tag: String, last: Char?): String {
        if (previous == null || previous.literal || next.literal || previous.json != next.json ||
            tag !in spaced || last == null || last.isWhitespace()) return ""
        return if (last.isLetterOrDigit() || last in ".,;:!?") " " else ""
    }

    private val spaced = setOf("en", "fr", "de", "ru", "pt", "es", "tr", "it", "vi", "ms", "id", "tl", "pl", "cs", "nl", "uk")

    fun parts(raw: String, mode: Int): List<Part> {
        val result = mutableListOf<Part>()
        fun literal(s: String) {
            if (s.isEmpty()) return
            result.add(Part(s,true))
        }
        fun chunk(s: String, json: Boolean) {
            if (s.isEmpty()) return
            val first = s.indexOfFirst { it.isLetter() || it.isHighSurrogate() }
            if (first < 0) return literal(s)
            literal(s.takeWhile { it.isWhitespace() })
            val value = s.trim()
            var at = 0
            while (at < value.length) {
                var end = minOf(at + 180,value.length)
                if (end < value.length) {
                    val split = value.lastIndexOfAny(charArrayOf(' ','，',','),end-1)
                    if (split > at+60) end = split+1
                    if (value[end-1].isHighSurrogate()) end--
                }
                val part = value.substring(at,end)
                val body = part.trimEnd()
                val previous = result.lastOrNull()
                // Group adjacent sentences within the same paragraph to give
                // the decoder context, never crossing a protected literal.
                if (raw.length > 180 && previous != null && !previous.literal &&
                    previous.json == json && previous.text.length + body.length <= 180) {
                    result[result.lastIndex] = Part(previous.text + body, false, json)
                } else result.add(Part(body, false, json))
                literal(part.takeLastWhile { it.isWhitespace() })
                at = end
            }
            literal(s.takeLastWhile { it.isWhitespace() })
        }
        fun prose(s: String,json: Boolean) {
            var start = 0
            for (match in token.findAll(s)) {
                val before = s.substring(start,match.range.first)
                var cursor = 0
                if (mode != 1) for (m in cuts.findAll(before)) {
                    chunk(before.substring(cursor,m.range.last+1),json)
                    cursor = m.range.last+1
                }
                chunk(before.substring(cursor),json)
                literal(match.value)
                start = match.range.last+1
            }
            var cursor = start
            if (mode != 1) for (m in cuts.findAll(s,start)) {
                chunk(s.substring(cursor,m.range.last+1),json)
                cursor = m.range.last+1
            }
            chunk(s.substring(cursor),json)
        }
        val text = if (mode == 3) raw.replace(Regex("\\s+")," ") else raw
        val json = mode in listOf(0,2) && text.trimStart().firstOrNull() in listOf('{','[') && quoted.containsMatchIn(text)
        var index = 0
        if (json) for (m in quoted.findAll(text)) {
            if (m.value.endsWith(':') || '\\' in m.value) continue
            val inner = m.groups[1]!!
            literal(text.substring(index,inner.range.first))
            prose(inner.value,true)
            index = inner.range.last+1
        } else if (mode != 3) for (m in markup.findAll(text)) {
            prose(text.substring(index,m.range.first),false)
            literal(m.value)
            index = m.range.last+1
        }
        if (json) literal(text.substring(index)) else prose(text.substring(index),false)
        return result
    }
}
