// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin

import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber

/**
 * Pinyin annotations for handwritten candidates.
 *
 * The table uses pinyin-data and the bundled helper tables (see handwriting/SOURCES.txt).
 * It is stored as a plain asset, so lookups never touch the pinyin
 * engine, the clipboard or the network.
 *
 * The asset holds exactly one reading per character. Polyphones therefore carry a small curated
 * alternative list ([polysemy]) that [annotate] renders as `xíng/háng`, so a candidate strip can
 * tell 行 apart from 形 without shipping a second dictionary.
 */
internal object HandwritingPinyin {
    private const val ASSET = "handwriting/pinyin.tsv"

    private val table: Map<Char, String> by lazy { load() }

    // Keep extended readings out of the Char-keyed spelling and voice lexicons.
    private val extended: Map<Int, String> by lazy {
        runCatching { appContext.assets.open(ASSET).bufferedReader().useLines(::parseExtended) }
            .onFailure { Timber.w(it, "extended handwriting pinyin unavailable") }
            .getOrDefault(emptyMap())
    }

    /** Immutable character→reading table, used by the spelling suggester as a compact lexicon. */
    internal fun readingMap(): Map<Char, String> = table

    /**
     * Curated multi-reading characters. The first entry repeats the asset reading so a polyphone
     * keeps a stable primary pronunciation; only common readings are listed to stay honest.
     */
    private val polysemy: Map<Char, List<String>> = mapOf(
        '行' to listOf("xíng", "háng"),
        '重' to listOf("zhòng", "chóng"),
        '长' to listOf("cháng", "zhǎng"),
        '乐' to listOf("lè", "yuè"),
        '为' to listOf("wéi", "wèi"),
        '还' to listOf("hái", "huán"),
        '得' to listOf("dé", "de", "děi"),
        '着' to listOf("zhe", "zháo", "zhuó"),
        '了' to listOf("le", "liǎo"),
        '都' to listOf("dōu", "dū"),
        '干' to listOf("gān", "gàn"),
        '发' to listOf("fā", "fà"),
        '大' to listOf("dà", "dài"),
        '朝' to listOf("cháo", "zhāo"),
        '少' to listOf("shǎo", "shào"),
        '好' to listOf("hǎo", "hào"),
        '教' to listOf("jiāo", "jiào"),
        '结' to listOf("jié", "jiē"),
        '解' to listOf("jiě", "xiè"),
        '数' to listOf("shù", "shǔ"),
        '相' to listOf("xiāng", "xiàng"),
        '兴' to listOf("xìng", "xīng"),
        '中' to listOf("zhōng", "zhòng"),
        '便' to listOf("biàn", "pián"),
        '分' to listOf("fēn", "fèn"),
        '会' to listOf("huì", "kuài"),
        '曾' to listOf("céng", "zēng"),
        '藏' to listOf("cáng", "zàng"),
        '曲' to listOf("qū", "qǔ"),
        '薄' to listOf("báo", "bó"),
        '转' to listOf("zhuǎn", "zhuàn"),
        '传' to listOf("chuán", "zhuàn"),
        '处' to listOf("chù", "chǔ"),
        '当' to listOf("dāng", "dàng"),
        '应' to listOf("yīng", "yìng"),
        '量' to listOf("liáng", "liàng"),
        '强' to listOf("qiáng", "qiǎng", "jiàng"),
        '空' to listOf("kōng", "kòng"),
        '血' to listOf("xuè", "xiě"),
    )

    /** Every common reading of [ch]; a polyphone lists all of them, others exactly one. */
    fun readingsOf(ch: Char): List<String> = polysemy[ch] ?: listOfNotNull(table[ch])

    /** Primary readings for [text] joined with spaces, or null when any character lacks one. */
    fun of(text: String): String? = annotate(text, table, supplementary = { extended[it] })

    internal fun of(text: String, readings: Map<Char, String>): String? = annotate(text, readings)

    /**
     * Candidate annotation with polyphone alternatives, e.g. `行走` → `xíng/háng zǒu`.
     * Null when any character has no reading at all, so the strip never shows half a reading.
     */
    fun annotate(text: String): String? = annotate(text, table, polysemy) { extended[it] }

    internal fun annotate(
        text: String,
        readings: Map<Char, String>,
        alternatives: Map<Char, List<String>> = emptyMap(),
        supplementary: (Int) -> String? = { null },
    ): String? {
        if (text.isEmpty()) return null
        val parts = ArrayList<String>(text.length)
        var at = 0
        while (at < text.length) {
            val cp = text.codePointAt(at)
            val reading = if (cp > 0xffff) supplementary(cp) else {
                // Canonical equivalents are for reading lookup only. Never normalize output.
                val ch = if (cp in 0xf900..0xfaff) {
                    java.text.Normalizer.normalize(cp.toChar().toString(), java.text.Normalizer.Form.NFC)
                        .singleOrNull() ?: cp.toChar()
                } else cp.toChar()
                alternatives[ch]?.takeIf { it.isNotEmpty() }?.joinToString("/") ?: readings[ch]
            }
            parts += reading ?: return null
            at += Character.charCount(cp)
            if (at < text.length) {
                val selector = text.codePointAt(at)
                if (selector in 0xfe00..0xfe0f || selector in 0xe0100..0xe01ef)
                    at += Character.charCount(selector)
            }
        }
        return parts.joinToString(" ")
    }

    internal fun parseExtended(lines: Sequence<String>): Map<Int, String> {
        val result = HashMap<Int, String>()
        val shared = HashMap<String, String>()
        for (line in lines) {
            if (line.length < 4 || line[2] != '\t' || !Character.isSurrogatePair(line[0], line[1])) continue
            val reading = line.substring(3)
            if (reading.isBlank() || '\t' in reading) continue
            result[line.codePointAt(0)] = shared.getOrPut(reading) { reading }
        }
        return result
    }

    /** Parses `char<TAB>reading` lines; malformed or duplicated entries are ignored. */
    internal fun parse(lines: Sequence<String>): Map<Char, String> {
        val out = LinkedHashMap<Char, String>()
        for (line in lines) {
            val tab = line.indexOf('\t')
            if (tab != 1 || line.length <= tab + 1) continue
            out[line[0]] = line.substring(tab + 1)
        }
        return out
    }

    private fun load(): Map<Char, String> = runCatching {
        appContext.assets.open(ASSET).bufferedReader().useLines(::parse)
    }.onFailure { Timber.w(it, "handwriting pinyin table unavailable") }.getOrDefault(emptyMap())
}
