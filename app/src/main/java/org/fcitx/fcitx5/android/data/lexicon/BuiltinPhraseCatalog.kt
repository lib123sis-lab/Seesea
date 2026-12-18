// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase

/**
 * Separates the builtin phrase set ([SystemPhraseDefaults]) from the rows the
 * 「拼音自定义词组」editor shows.
 *
 * The editor and the native engine share one file (`data/pinyin/customphrase`), and the native
 * save path rewrites the whole file from `key,order=value` lines, so a marker comment cannot
 * survive a save. Builtin rows are therefore recognised by their `(key, value)` pair: the editor
 * hides them, and every save writes them back. The product ships with an empty user list while
 * the builtin abbreviations (`xs` → 🤣 …) stay active from the very first input.
 */
internal object BuiltinPhraseCatalog {

    val phrases: List<SystemPhraseDefaults.Phrase> = SystemPhraseDefaults.Builtin

    fun isBuiltin(entry: PinyinCustomPhrase): Boolean =
        phrases.any { it.key == entry.key && it.value == entry.value }

    /** Rows the editor may show and edit: everything the user owns, builtin rows excluded. */
    fun visible(entries: List<PinyinCustomPhrase>): List<PinyinCustomPhrase> =
        entries.filterNot(::isBuiltin)

    /**
     * Payload to persist: builtin rows first, then the user's rows. A user row that is exactly a
     * builtin row is dropped (the builtin copy already covers it), while a user row that reuses a
     * builtin key with another value is kept, so an override still works.
     */
    fun compose(userEntries: List<PinyinCustomPhrase>): List<PinyinCustomPhrase> {
        val builtin = phrases.map { PinyinCustomPhrase(it.key, it.order, it.value) }
        val result = ArrayList<PinyinCustomPhrase>(builtin.size + userEntries.size)
        result.addAll(builtin)
        for (entry in userEntries) {
            if (builtin.any { it.key == entry.key && it.value == entry.value }) continue
            result.add(entry)
        }
        return result
    }

    fun orderOf(key: String, value: String): Int? =
        phrases.firstOrNull { it.key == key && it.value == value }?.order

    /**
     * Fcitx places a custom phrase at the 1-based position named by its order: the addon builds
     * `CustomPhraseCandidateWord(..., result.order() - 1, ...)` and inserts at that index of the
     * whole candidate list (`im/pinyin/pinyin.cpp`, `maybeApplyExtraCandidates`). This pure mirror
     * lets JVM tests assert the shipped ordering without the native engine:
     * `candidatesFor("xs", listOf("笑死", "消失"))` yields `[笑死, 🤣, 消失]`.
     */
    fun candidatesFor(code: String, engineCandidates: List<String>): List<String> {
        val matching = phrases.filter { it.key == code }.sortedBy { it.order }
        if (matching.isEmpty()) return engineCandidates
        val result = ArrayList<String>(engineCandidates.size + matching.size)
        result.addAll(engineCandidates)
        for (phrase in matching) {
            val at = (phrase.order - 1).coerceIn(0, result.size)
            result.add(at, phrase.value)
        }
        return result
    }
}
