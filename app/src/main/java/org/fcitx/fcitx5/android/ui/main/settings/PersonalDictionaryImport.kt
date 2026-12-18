// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import java.io.File
import java.io.InputStreamReader
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.text.Normalizer
import org.fcitx.fcitx5.android.data.dict.UserDictEntry

/** Legacy TSV stores positions. Rime headers explicitly switch the third field to frequency. */
internal object PersonalDictionaryImport {
    private val separator = Regex("""[ '’]+""")
    private val tone = Regex("""(?<=[a-zü])[1-5](?=[a-zü]|$)""")
    private val marks = Regex("""[\u0300\u0301\u0304\u030C]""")

    /** Only normalize pinyin spelling. Preserve malformed characters for the normal validator. */
    fun normalizePinyin(raw: String): String {
        if (raw.all { it in 'a'..'z' }) return raw
        val latin = raw.trim().lowercase().replace("u:", "v")
        val unaccented = marks.replace(Normalizer.normalize(latin, Normalizer.Form.NFD), "")
            .replace("u\u0308", "v")
        return tone.replace(separator.replace(unaccented, ""), "")
    }

    fun parse(text: String): List<UserDictEntry> = Rows().let { rows ->
        text.lineSequence().mapNotNull(rows::parseLine).toList().also { rows.finish() }
    }

    // Probe past ASCII-only headers. Once the first non-ASCII block selects a decoder,
    // any later malformed byte rejects the staged file; never retry after emitting rows.
    private fun encoding(source: File, checkCancelled: () -> Unit): Charset {
        val header = ByteArray(4)
        val n = source.inputStream().use { it.read(header) }
        fun starts(vararg bytes: Int) = n >= bytes.size && bytes.indices.all {
            (header[it].toInt() and 255) == bytes[it]
        }
        require(!starts(0x50, 0x4b, 3, 4) && !starts(0x1f, 0x8b)) { "Compressed dictionary" }
        if (starts(0xff, 0xfe) || starts(0xfe, 0xff)) return Charsets.UTF_16
        if (starts(0xef, 0xbb, 0xbf)) return Charsets.UTF_8
        return try {
            InputStreamReader(source.inputStream(), Charsets.UTF_8.newDecoder()).use { input ->
                val chunk = CharArray(8192)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0 || (0 until count).any { chunk[it].code > 127 }) break
                    checkCancelled()
                }
            }
            Charsets.UTF_8
        } catch (_: CharacterCodingException) {
            Charset.forName("GB18030")
        }
    }

    fun read(source: File, emit: (UserDictEntry) -> Unit) = read(source, {}, emit)

    fun read(source: File, checkCancelled: () -> Unit, emit: (UserDictEntry) -> Unit) {
        val rows = Rows()
        val decoder = encoding(source, checkCancelled).newDecoder()
        InputStreamReader(source.inputStream(), decoder).buffered().use { reader ->
            val chars = CharArray(8192)
            val line = StringBuilder()
            fun flush() {
                rows.parseLine(line.toString())?.let(emit)
                line.clear()
            }
            while (true) {
                checkCancelled()
                val n = reader.read(chars)
                if (n < 0) break
                for (i in 0 until n) {
                    val c = chars[i]
                    if (c == '\n' || c == '\r') flush()
                    else {
                        require(line.length < 8192 && c != '\u0000')
                        line.append(c)
                    }
                }
            }
            flush()
            rows.finish()
        }
    }

    private class Rows {
        private var header = false
        private var rime = false
        private var started = false
        fun finish() = require(!header) { "Incomplete Rime header" }

        fun parseLine(raw: String): UserDictEntry? {
            val line = raw.removePrefix("\uFEFF")
            if (line.isBlank() || line.trimStart().startsWith('#')) return null
            if (!started && line.trim() == "---") {
                started = true
                header = true
                rime = true
                return null
            }
            if (header) {
                if (line.trim() == "...") header = false
                return null
            }
            started = true
            val cells = when {
                '\t' in line -> line.split('\t', limit = 5)
                ',' in line -> csv(line)
                else -> line.trim().split(separator, limit = 4)
            }
            val rank = cells.getOrNull(2)?.trim().orEmpty()
            val code = normalizePinyin(cells.getOrNull(1).orEmpty())
            // A frequency must never pin a word at that index.
            val frequency = if (rime && rank.isNotEmpty()) {
                val value = rank.removeSuffix("%").toDouble()
                require(value.isFinite() && value >= 0)
                value.toInt().coerceIn(1, 99)
            } else null
            return UserDictEntry(
                word = cells.first().trim(), code = code,
                weight = frequency ?: org.fcitx.fcitx5.android.data.dict.UserDictStore.DEFAULT_WEIGHT,
                position = if (rime || rank.isBlank()) null else rank.toIntOrNull() ?: 0,
                translation = if (rime) "" else cells.getOrNull(3).orEmpty()
            )
        }

        private fun csv(line: String): List<String> {
            val cells = mutableListOf<String>()
            val cell = StringBuilder()
            var quoted = false
            var i = 0
            while (i < line.length) {
                val c = line[i++]
                when {
                    c == '"' && quoted && line.getOrNull(i) == '"' -> {
                        cell.append(c)
                        i++
                    }
                    c == '"' -> quoted = !quoted
                    c == ',' && !quoted -> {
                        cells.add(cell.toString())
                        cell.clear()
                    }
                    else -> cell.append(c)
                }
            }
            require(!quoted) { "Unclosed quoted field" }
            cells.add(cell.toString())
            return cells
        }
    }
}
