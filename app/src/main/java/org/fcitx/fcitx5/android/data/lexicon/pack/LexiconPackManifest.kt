// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon.pack

import java.io.File

/**
 * Metadata of an externally installed lexicon pack (`files/lexicon/packs/<id>/<version>/manifest.json`).
 *
 * The format deliberately stays flat JSON so the same file can be produced by
 * `tools/gen_lexicon_pack.mjs` and parsed without pulling a JSON library into unit tests.
 */
data class LexiconPackManifest(
    val schema: String,
    val version: Int,
    val createdAt: String,
    val wordCount: Int,
    val minAppVersion: Int,
    val notes: String
) {
    companion object {
        const val SCHEMA = "penguin-lexicon/1"
        private val ISO_UTC = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z$")

        fun read(file: File): LexiconPackManifest =
            parse(file.readText(Charsets.UTF_8))

        fun parse(text: String): LexiconPackManifest {
            val json = MiniJson.parseObject(text)
            fun string(key: String): String =
                json[key] as? String ?: throw IllegalArgumentException("manifest.json: missing string '$key'")
            fun int(key: String): Int {
                val value = json[key] ?: throw IllegalArgumentException("manifest.json: missing number '$key'")
                return when (value) {
                    is Int -> value
                    is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt()
                    else throw IllegalArgumentException("manifest.json: '$key' is out of range")
                    else -> throw IllegalArgumentException("manifest.json: '$key' must be an integer")
                }
            }

            val schema = string("schema")
            require(schema == SCHEMA) { "manifest.json: unsupported schema '$schema' (want '$SCHEMA')" }
            val version = int("version").also { require(it >= 1) { "manifest.json: version must be >= 1" } }
            val createdAt = string("createdAt").also {
                require(ISO_UTC.matches(it)) { "manifest.json: createdAt must be an ISO-8601 UTC timestamp" }
            }
            val wordCount = int("wordCount").also { require(it >= 0) { "manifest.json: wordCount must be >= 0" } }
            val minAppVersion = int("minAppVersion").also {
                require(it >= 0) { "manifest.json: minAppVersion must be >= 0" }
            }
            val notes = json["notes"] as? String ?: ""
            return LexiconPackManifest(schema, version, createdAt, wordCount, minAppVersion, notes)
        }
    }
}

/** Minimal JSON reader for the flat manifest object (strings, integers, booleans, null). */
internal object MiniJson {
    fun parseObject(text: String): Map<String, Any?> {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.requireEnd()
        require(value is Map<*, *>) { "manifest.json: top level must be an object" }
        @Suppress("UNCHECKED_CAST")
        return value as Map<String, Any?>
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun requireEnd() {
            skipWhitespace()
            require(index == text.length) { "manifest.json: trailing characters at $index" }
        }

        fun parseValue(): Any? {
            skipWhitespace()
            require(index < text.length) { "manifest.json: unexpected end of input" }
            return when (val c = text[index]) {
                '{' -> parseObject()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> if (c == '-' || c in '0'..'9') parseNumber()
                else throw IllegalArgumentException("manifest.json: unexpected '$c' at $index")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            index++ // {
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') { index++; return result }
            while (true) {
                skipWhitespace()
                require(peek() == '"') { "manifest.json: expected string key at $index" }
                val key = parseString()
                skipWhitespace()
                require(peek() == ':') { "manifest.json: expected ':' at $index" }
                index++
                result[key] = parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> { index++; return result }
                    else -> throw IllegalArgumentException("manifest.json: expected ',' or '}' at $index")
                }
            }
        }

        private fun parseString(): String {
            index++ // opening quote
            val sb = StringBuilder()
            while (true) {
                require(index < text.length) { "manifest.json: unterminated string" }
                when (val c = text[index++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        require(index < text.length) { "manifest.json: unterminated escape" }
                        when (val e = text[index++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(index + 4 <= text.length) { "manifest.json: bad \\u escape" }
                                val hex = text.substring(index, index + 4)
                                index += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("manifest.json: bad escape '\\$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun parseNumber(): Any {
            val start = index
            if (peek() == '-') index++
            while (index < text.length && text[index] in '0'..'9') index++
            var isDouble = false
            if (index < text.length && text[index] == '.') {
                isDouble = true
                index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                isDouble = true
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            val raw = text.substring(start, index)
            return if (isDouble) raw.toDouble() else raw.toLong()
        }

        private fun expect(word: String) {
            require(text.startsWith(word, index)) { "manifest.json: expected '$word' at $index" }
            index += word.length
        }

        private fun peek(): Char {
            require(index < text.length) { "manifest.json: unexpected end of input" }
            return text[index]
        }

        private fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }
    }
}
