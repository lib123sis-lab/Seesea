// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

private fun selector(cp: Int) = cp in 0xfe00..0xfe0f || cp in 0xe0100..0xe01ef

private fun glyphEnd(text: String, start: Int): Int {
    var end = start + Character.charCount(text.codePointAt(start))
    while (end < text.length && selector(text.codePointAt(end))) {
        end += Character.charCount(text.codePointAt(end))
    }
    return end
}

internal fun handwritingLastGlyph(text: String): String = handwritingTail(text, 1)

internal fun handwritingTail(text: String, count: Int): String {
    require(count >= 0)
    var end = text.length
    var left = count
    while (end > 0 && left > 0) {
        val cp = text.codePointBefore(end)
        end -= Character.charCount(cp)
        if (!selector(cp)) left--
    }
    return text.substring(end)
}

/** Preserve explicit variants, compatibility ideographs and supplementary characters verbatim.
 * Keep adjacent ordinary Han together for phrase-sensitive conversions such as 头发 → 頭髮. */
internal inline fun convertHandwritingRuns(text: String, convert: (String) -> String): String {
    var start = 0
    var at = 0
    var result: StringBuilder? = null
    while (at < text.length) {
        val end = glyphEnd(text, at)
        if (end != at + 1 || text[at] in '\uf900'..'\ufaff') {
            if (result == null) result = StringBuilder(text.length)
            if (start < at) result.append(convert(text.substring(start, at)))
            result.append(text, at, end)
            start = end
        }
        at = end
    }
    if (result == null) return convert(text)
    if (start < at) result.append(convert(text.substring(start)))
    return result.toString()
}

/** A missing glyph must remain distinguishable, even when the system has no matching font.
 * Identify each unavailable scalar; never change the recognition result or its selection key. */
internal inline fun handwritingDisplayText(text: String, supported: (String) -> Boolean): String {
    var start = 0
    var at = 0
    var result: StringBuilder? = null
    while (at < text.length) {
        val end = glyphEnd(text, at)
        val cp = text.codePointAt(at)
        if (cp >= 0x3000 && !supported(text.substring(at, end))) {
            if (result == null) result = StringBuilder(text.length)
            if (start == at && at > 0) result.append(' ')
            result.append(text, start, at)
            var index = at
            while (index < end) {
                val value = text.codePointAt(index)
                result.append("U+").append(value.toString(16).uppercase().padStart(4, '0'))
                index += Character.charCount(value)
                if (index < end) result.append(' ')
            }
            start = end
        }
        at = end
    }
    return result?.append(text, start, at)?.toString() ?: text
}
