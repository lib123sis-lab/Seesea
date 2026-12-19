// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/**
 * One recorded evaluation attempt. Coordinates are dp in canvas space, exactly like the normal
 * handwriting pipeline; timestamps are event times in milliseconds. The format is deliberately
 * self-contained so a pulled file can be replayed by a JVM test without Android classes.
 */
internal data class HandwritingEvalSample(
    val char: String,
    val codePoint: Int,
    val attempt: Int,
    val density: Float,
    val strokes: List<List<FloatArray>>,
    val eventTimes: List<LongArray> = emptyList(),
) {
    fun toJson(): String = buildString {
        append('{')
        append("\"version\":2")
        append(",\"char\":").append(EvalJson.quote(char))
        append(",\"codePoint\":").append(codePoint)
        append(",\"attempt\":").append(attempt)
        append(",\"density\":").append(density)
        append(",\"chinese\":true")
        append(",\"strokes\":[")
        strokes.forEachIndexed { s, stroke ->
            if (s > 0) append(',')
            append('[')
            stroke.forEachIndexed { i, point ->
                if (i > 0) append(',')
                append('[').append(point[0]).append(',').append(point[1]).append(']')
            }
            append(']')
        }
        append(']')
        if (eventTimes.isNotEmpty()) {
            append(",\"eventTimesMs\":[")
            eventTimes.forEachIndexed { s, times ->
                if (s > 0) append(',')
                append('[')
                times.forEachIndexed { i, t ->
                    if (i > 0) append(',')
                    append(t)
                }
                append(']')
            }
            append(']')
        }
        append('}')
    }

    companion object {
        fun fromJson(text: String): HandwritingEvalSample? =
            runCatching { fromElement(EvalJson.parse(text)) }.getOrNull()

        /** Reads a whole capture session written by [batchToJson]; malformed entries are skipped. */
        fun listFromJson(text: String): List<HandwritingEvalSample> = runCatching {
            val root = EvalJson.parse(text) as? List<*> ?: return emptyList()
            root.mapNotNull { fromElement(it) }
        }.getOrDefault(emptyList())

        fun batchToJson(samples: List<HandwritingEvalSample>): String =
            samples.joinToString(prefix = "[", postfix = "]", separator = ",") { it.toJson() }

        private fun fromElement(element: Any?): HandwritingEvalSample? {
            @Suppress("UNCHECKED_CAST")
            val root = element as? Map<String, Any?> ?: return null
            val char = root["char"] as? String ?: return null
            if (char.codePointCount(0, char.length) != 1) return null
            val codePoint = (root["codePoint"] as? Number)?.toInt() ?: char.codePointAt(0)
            if (codePoint != char.codePointAt(0)) return null
            val attempt = (root["attempt"] as? Number)?.toInt() ?: return null
            if (attempt !in 1..3) return null
            val density = (root["density"] as? Number)?.toFloat() ?: return null
            if (!density.isFinite() || density <= 0f) return null
            val rawStrokes = root["strokes"] as? List<*> ?: return null
            if (rawStrokes.isEmpty() || rawStrokes.size > 256) return null
            var points = 0
            val strokes = rawStrokes.map { rawStroke ->
                val stroke = rawStroke as? List<*> ?: return null
                if (stroke.isEmpty() || stroke.size > 32768) return null
                points += stroke.size
                if (points > 32768) return null
                stroke.map { rawPoint ->
                    val point = rawPoint as? List<*> ?: return null
                    if (point.size != 2) return null
                    val x = (point[0] as? Number)?.toFloat() ?: return null
                    val y = (point[1] as? Number)?.toFloat() ?: return null
                    if (!x.isFinite() || !y.isFinite()) return null
                    floatArrayOf(x, y)
                }
            }
            val rawTimes = root["eventTimesMs"] as? List<*> ?: emptyList<Any?>()
            if (rawTimes.isNotEmpty() && rawTimes.size != strokes.size) return null
            var previous = -1L
            val times = if (rawTimes.isEmpty()) emptyList() else rawTimes.mapIndexed { index, rawTime ->
                val line = rawTime as? List<*> ?: return null
                if (line.size != strokes[index].size) return null
                line.map { raw ->
                    val value = (raw as? Number)?.toLong() ?: return null
                    if (value < 0 || value < previous) return null
                    previous = value
                    value
                }.toLongArray()
            }
            return HandwritingEvalSample(char, codePoint, attempt, density, strokes, times)
        }
    }
}

/** Minimal JSON reader for the fixed evaluation schema; avoids Android's stubbed org.json in JVM tests. */
internal object EvalJson {
    fun quote(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.skipWhitespace()
        if (!reader.done()) throw IllegalArgumentException("Trailing JSON data at ${reader.position}")
        return value
    }

    private class Reader(private val text: String) {
        var position = 0
            private set

        fun done(): Boolean = position >= text.length

        fun skipWhitespace() {
            while (!done() && text[position].isWhitespace()) position++
        }

        fun value(): Any? {
            skipWhitespace()
            if (done()) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val c = text[position]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalArgumentException("Unexpected '$c' at $position")
            }
        }

        private fun obj(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                position++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = string()
                skipWhitespace()
                expect(':')
                result[key] = value()
                skipWhitespace()
                when {
                    peek(',') -> position++
                    peek('}') -> { position++; return result }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $position")
                }
            }
        }

        private fun array(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek(']')) {
                position++
                return result
            }
            while (true) {
                result.add(value())
                skipWhitespace()
                when {
                    peek(',') -> position++
                    peek(']') -> { position++; return result }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $position")
                }
            }
        }

        private fun string(): String {
            expect('"')
            val result = StringBuilder()
            while (true) {
                if (done()) throw IllegalArgumentException("Unterminated string")
                when (val c = text[position++]) {
                    '"' -> return result.toString()
                    '\\' -> {
                        if (done()) throw IllegalArgumentException("Unterminated escape")
                        when (val escaped = text[position++]) {
                            '"' -> result.append('"')
                            '\\' -> result.append('\\')
                            '/' -> result.append('/')
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000c')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                if (position + 4 > text.length) throw IllegalArgumentException("Bad unicode escape")
                                result.append(text.substring(position, position + 4).toInt(16).toChar())
                                position += 4
                            }
                            else -> throw IllegalArgumentException("Bad escape \\$escaped")
                        }
                    }
                    else -> result.append(c)
                }
            }
        }

        private fun number(): Double {
            val start = position
            if (peek('-')) position++
            while (!done() && (text[position].isDigit() || text[position] == '.' || text[position] == 'e' || text[position] == 'E' || text[position] == '+' || text[position] == '-')) position++
            val raw = text.substring(start, position)
            return raw.toDoubleOrNull() ?: throw IllegalArgumentException("Bad number '$raw' at $start")
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!text.startsWith(word, position)) throw IllegalArgumentException("Bad literal at $position")
            position += word.length
            return value
        }

        private fun expect(c: Char) {
            skipWhitespace()
            if (done() || text[position] != c) throw IllegalArgumentException("Expected '$c' at $position")
            position++
        }

        private fun peek(c: Char): Boolean = !done() && text[position] == c
    }
}
