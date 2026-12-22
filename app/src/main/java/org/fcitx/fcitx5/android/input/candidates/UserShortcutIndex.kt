// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.dict.DictionaryPacks
import org.fcitx.fcitx5.android.data.dict.SharedPreferencesUserDictStorage
import org.fcitx.fcitx5.android.data.dict.UserDictEntry
import org.fcitx.fcitx5.android.data.dict.UserDictStore
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.lexicon.BuiltinPhraseCatalog
import org.fcitx.fcitx5.android.data.pinyin.CustomPhraseManager
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase

/** Immutable per-code index. Reads on the candidate path do no file or JNI work. */
internal class UserShortcutIndex(rows: List<PinyinCustomPhrase>, personal: List<UserDictEntry> = emptyList()) {
    private val inkWords = personal.mapTo(hashSetOf()) { it.word }
    fun containsInkWord(word: String) = word in inkWords

    private val curated = personal.filter { it.code.isNotEmpty() }.map {
        PinyinCustomPhrase(it.code, it.position ?: NATURAL, it.word)
    }.sortedBy { it.order }
    private val custom = curated.groupBy { it.key }
    private val active = (curated + BuiltinPhraseCatalog.visible(rows).filter {
        it.enabled && it.value.isNotBlank() && it.key.isNotEmpty() &&
            it.key.all { ch -> ch in 'a'..'z' } && !it.value.startsWith('$')
    }).distinctBy { it.key to it.value }.sortedBy { it.order }
    private val letters = active.groupBy { it.key }
    private val digits = active.groupBy { NineKeyCandidateRules.encodeDigits(it.key) }

    private fun supplement(
        original: List<PinyinCustomPhrase>, code: String, nine: Boolean, selected: String? = null
    ): List<PinyinCustomPhrase> {
        val packs = DictionaryPacks.current
        if (packs.isEmpty() || code.isBlank()) return original
        val extra = ArrayList<PinyinCustomPhrase>()
        val seen = original.mapTo(hashSetOf()) { it.value }
        for (pack in packs) {
            for (entry in pack.find(code, nine, selected)) {
                if (!seen.add(entry.word)) continue
                extra.add(PinyinCustomPhrase(entry.code, entry.position ?: NATURAL, entry.word))
                if (extra.size >= 128) break
            }
            if (extra.size >= 128) break
        }
        if (extra.isEmpty()) return original
        return (original + extra).distinctBy { it.value }.sortedBy { it.order }
    }

    fun first(code: String): String? {
        val key = code.lowercase().replace("'", "").replace(" ", "")
        return supplement(letters[key].orEmpty(), key, false).firstOrNull { it.order == 1 }?.value
    }

    fun personal(code: String): List<PinyinCustomPhrase> {
        val key = code.lowercase().replace("'", "").replace(" ", "")
        return supplement(custom[key].orEmpty(), key, false)
    }

    fun matches(code: String, hidden: Set<String>, selected: String?): List<PinyinCustomPhrase> {
        val bucket = digits[code].orEmpty()
            .filter { selected == null || selected == it.key }
        return supplement(bucket, selected ?: code, selected == null, selected)
            .filter { it.value !in hidden && NineKeyCandidateRules.encodeDigits(it.key) == code }
            .distinctBy { it.value }
    }

    companion object {
        private const val NATURAL = Int.MAX_VALUE

        @Volatile var current = UserShortcutIndex(emptyList())
            private set

        /** Called after native engine startup and after an editor write, never from a key callback. */
        @Synchronized
        fun reload() {
            val rows = runCatching {
                PersonalRestoreWriteGate.APP.openHandle().use { permit ->
                    CustomPhraseManager.loadAdmitted(permit)?.toList().orEmpty()
                }
            }.getOrDefault(emptyList())
            runCatching { DictionaryPacks.load(FcitxApplication.getInstance()) }
            val personal = runCatching {
                UserDictStore(SharedPreferencesUserDictStorage(FcitxApplication.getInstance())).entries()
            }.getOrDefault(emptyList())
            current = UserShortcutIndex(rows, personal)
        }

        /** Keep untouched native tickets paired with their text, even for repeated labels.
         * Nine-key rows already have local indices. Only full-keyboard literals need new ones. */
        fun place(
            texts: Array<String>, indices: IntArray, rows: List<PinyinCustomPhrase>, literalBase: Int?,
        ): Pair<Array<String>, IntArray> {
            val base = ArrayList<String>(texts.size)
            val original = hashMapOf<String, ArrayDeque<Int>>()
            texts.forEachIndexed { i, text ->
                if (indices[i] != NineKeyLocalCandidates.PLACEHOLDER_INDEX) {
                    base.add(text)
                    original.getOrPut(text) { ArrayDeque() }.addLast(indices[i])
                }
            }
            val literals = if (literalBase == null) emptyMap() else
                rows.indices.associate { rows[it].value to literalBase - it }
            val placed = insert(base, rows)
            val tickets = IntArray(placed.size) { i ->
                val word = placed[i]
                literals[word] ?: original.getValue(word).removeFirst()
            }
            return placed.toTypedArray() to tickets
        }

        fun insert(base: List<String>, rows: List<PinyinCustomPhrase>): List<String> {
            if (rows.isEmpty()) return base
            val fixed = rows.filter { it.order != NATURAL }
            val positioned = fixed.mapTo(hashSetOf()) { it.value }
            val result = base.filterNotTo(arrayListOf()) { it in positioned }
            // Natural entries already returned by the decoder retain their relative order.
            val seen = result.toHashSet()
            rows.forEach { if (it.order == NATURAL && seen.add(it.value)) result.add(it.value) }
            var next = 0
            fixed.forEach {
                val at = (it.order - 1).coerceIn(next, result.size)
                result.add(at, it.value)
                next = at + 1
            }
            return result
        }
    }
}
