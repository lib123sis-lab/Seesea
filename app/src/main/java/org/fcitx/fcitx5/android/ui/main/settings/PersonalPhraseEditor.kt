// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.dict.PersonalDictionaryRepository.Row
import org.fcitx.fcitx5.android.data.dict.UserDictError
import org.fcitx.fcitx5.android.data.dict.UserDictException
import org.fcitx.fcitx5.android.data.dict.UserDictStore
import org.fcitx.fcitx5.android.data.lexicon.BuiltinPhraseCatalog
import org.fcitx.fcitx5.android.data.pinyin.CustomPhraseManager
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import java.io.File

/** Read the actual Fcitx phrase file. Never use example rows or a separate preferences pin map. */
internal object PersonalPhraseEditor {

    private fun load(permit: PersonalRestoreWriteGate.Permit): List<PinyinCustomPhrase> {
        CustomPhraseManager.loadAdmitted(permit)?.let { return it.toList() }
        val engine = FcitxApplication.getInstance().directBootAwareContext
        val file = File(engine.getExternalFilesDir(null) ?: engine.filesDir, "data/pinyin/customphrase")
        check(!file.exists()) { "Cannot read existing user phrases" }
        return emptyList()
    }

    @Synchronized
    fun combined(personal: List<Row>): List<Row> {
        val phrases = PersonalRestoreWriteGate.APP.openHandle().use { load(it) }
        val merged = personal.associateByTo(linkedMapOf()) { it.word to it.code }
        for (phrase in BuiltinPhraseCatalog.visible(phrases)) {
            val key = phrase.value to phrase.key
            val row = merged[key] ?: Row(
                phrase.value, phrase.key, UserDictStore.DEFAULT_WEIGHT, false, 0.0, phraseOnly = true
            )
            merged[key] = row.copy(phraseOrder = phrase.order)
        }
        return merged.values.sortedByDescending { it.phraseOrder == 1 }
    }

    /** Preserve disabled phrases, other codes and ordering gaps when assigning first place. */
    internal fun plan(
        current: List<PinyinCustomPhrase>, old: Row?, newWord: String?, code: String, first: Boolean
    ): List<PinyinCustomPhrase> {
        val list = current.toMutableList()
        if (old?.phraseOrder != null) {
            val prior = PinyinCustomPhrase(old.code, old.phraseOrder, old.word)
            check(list.count { it.key == prior.key && it.value == prior.value } == 1 && list.remove(prior))
        }
        if (newWord == null || code.isEmpty()) return list
        if (list.any { it.key == code && it.value == newWord } ||
            BuiltinPhraseCatalog.orderOf(code, newWord) != null
        ) throw UserDictException(UserDictError.DUPLICATE_WORD)
        val previous = old?.phraseOrder
        if (old != null && old.word == newWord && old.code == code &&
            previous != null && (previous == 1) == first
        ) return current
        val occupied = list.filter { it.key == code }.mapTo(hashSetOf()) { it.order }
        val order = when {
            first -> 1
            previous != null && previous < 0 -> previous
            previous != null && previous > 1 && previous !in occupied -> previous
            else -> (2..Int.MAX_VALUE).first { it !in occupied }
        }
        if (first) {
            var rank = 2
            list.indices.filter { list[it].key == code && list[it].enabled }
                .sortedBy { list[it].order }.forEach { i ->
                    val currentOrder = list[i].order
                    if (currentOrder < rank) list[i] = list[i].copy(order = rank)
                    rank = maxOf(rank, currentOrder) + 1
                }
        }
        list.add(PinyinCustomPhrase(code, order, newWord))
        return list
    }

    @Synchronized
    fun change(old: Row?, word: String?, code: String, first: Boolean, applyPersonal: () -> Unit) {
        PersonalRestoreWriteGate.APP.openHandle().use { permit ->
            val before = load(permit)
            val revised = plan(before, old, word, code, first)
            if (revised == before) {
                applyPersonal()
                return
            }
            val target = if (before.isEmpty()) BuiltinPhraseCatalog.compose(revised) else revised
            fun frequencies(rows: List<PinyinCustomPhrase>) = rows.groupingBy { it }.eachCount()
            try {
                CustomPhraseManager.saveAdmitted(target.toTypedArray(), permit)
                check(frequencies(load(permit)) == frequencies(target)) { "Phrase readback failed" }
                applyPersonal()
            } catch (error: Exception) {
                // Restore the exact prior list only if the editor still owns the changed snapshot.
                val now = load(permit)
                if (frequencies(now) == frequencies(target)) {
                    CustomPhraseManager.saveAdmitted(before.toTypedArray(), permit)
                    check(frequencies(load(permit)) == frequencies(before))
                }
                throw error
            }
        }
        org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.reload()
    }
}
