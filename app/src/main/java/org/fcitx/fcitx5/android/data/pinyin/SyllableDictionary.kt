/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin

import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin
import org.fcitx.fcitx5.android.utils.appContext

internal object SyllableDictionary {
    private const val TABLE_ASSET = "pinyin/syllable-chars.tsv"
    @Volatile
    var readings: Map<Char, String>? = null

    @Volatile
    var index: SyllableCharIndex? = null
        private set

    fun index(): SyllableCharIndex {
        index?.let { return it }
        synchronized(this) {
            index?.let { return it }
            val built = SyllableCharIndex(loadTable())
            index = built
            return built
        }
    }

    private fun loadTable(): Map<String, List<String>> {
        val legacy = runCatching { HandwritingPinyin.readingMap() }.getOrNull().orEmpty()
            .also { readings = it }
        val primary = runCatching {
            appContext.assets.open(TABLE_ASSET).bufferedReader().useLines { lines ->
                SyllableCharIndex.parseTable(lines)
            }
        }.getOrNull()
        return SyllableCharIndex.choose(primary) { SyllableCharIndex.legacyIndex(legacy) }
    }
}
