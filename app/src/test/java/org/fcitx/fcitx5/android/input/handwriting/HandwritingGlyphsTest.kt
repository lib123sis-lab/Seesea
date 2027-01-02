// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import java.io.File
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin
import org.fcitx.fcitx5.android.input.handwriting.offline.InkCodePoints
import org.fcitx.fcitx5.android.input.handwriting.offline.SingleGlyphDecoder
import org.junit.Assert.*
import org.junit.Test

class HandwritingGlyphsTest {
    private val variant = "边\uDB40\uDD00"

    @Test fun variantsSurviveScriptConversionAndSelection() {
        val input = "头发𠮷郎$variant"
        val converted = convertHandwritingRuns(input) { assertEquals("头发", it); "頭髮" }
        assertEquals("頭髮𠮷郎$variant", converted)
        assertEquals(variant, handwritingLastGlyph(input))
        assertEquals("𠮷郎$variant", handwritingTail(input, 3))
        assertEquals("", handwritingTail(input, 0))
        assertEquals("𠮷", handwritingLastGlyph("吉𠮷"))
        assertEquals("", handwritingLastGlyph(""))
        assertEquals("頭髮U+20BB7郎$variant", handwritingDisplayText(converted) { it != "𠮷" })
        assertEquals("U+8FB9 U+E0100", handwritingDisplayText(variant) { false })
        assertEquals("頭髮𠮷郎$variant", converted)
    }

    @Test fun actualAnnotationsPreserveSupplementaryAndSkipUnknown() {
        val file = File("src/main/assets/handwriting/pinyin.tsv")
        val table = file.useLines { HandwritingPinyin.parse(it) }
        val extended = file.useLines { HandwritingPinyin.parseExtended(it) }
        fun reading(text: String) = HandwritingPinyin.annotate(text, table, supplementary = extended::get)
        assertEquals("jí biáng tù", reading("𠮷𰻞兔"))
        assertEquals("láng liáng", reading("郎凉"))
        assertEquals(reading("边"), reading(variant))
        assertNull(reading("你\uDBFF\uDFFF"))
        assertNull(reading("\uD840"))
        assertEquals(table.size + extended.size, file.useLines { it.count() })
    }

    @Test fun singleGlyphRequiresRealModelEvidence() {
        fun decode(label: String) = SingleGlyphDecoder.decode(
            arrayOf(floatArrayOf(.01f, .99f)), arrayOf("", label), true)
        for (glyph in listOf("〇", "郎", "𠮷", "兔", "𰻞", variant)) {
            assertTrue(InkCodePoints.isHan(glyph.codePointAt(0)))
            assertEquals(glyph, decode(glyph).hanOnly.candidates.single().text)
        }
        for (invalid in listOf("中中", "\uD842", "\uDC00", "\u4dc0", "\uFE00", "𠮷A")) {
            assertTrue(decode(invalid).candidates.isEmpty())
        }
        for (symbol in listOf("！", "9", "，", "。")) {
            assertEquals(symbol, decode(symbol).candidates.single().text)
            assertTrue(decode(symbol).hanOnly.candidates.isEmpty())
        }
    }
}
