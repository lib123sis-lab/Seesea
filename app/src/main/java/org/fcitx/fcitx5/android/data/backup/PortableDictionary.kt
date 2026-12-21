// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.dict.*

/** Restore the complete store, never replay an import (which would change batch ownership). */
internal object PortableDictionary {
    const val MAX_BYTES = 16 * 1024 * 1024

    @Serializable
    private data class Snapshot(
        val version: Int = UserDictStore.VERSION,
        val entries: List<UserDictEntry> = emptyList(),
        val phraseTerms: List<UserDictEntry> = emptyList(),
        val batches: List<Batch> = emptyList(),
    )

    @Serializable
    private data class Batch(val id: String, val name: String, val createdAt: Long, val keys: List<UserDictKey>)

    // Old stores can retain positions without codes and references to deleted
    // rows. Mirror the live reader on a copy, never relax archive validation.
    fun export(raw: String): ByteArray? {
        require(raw.length <= MAX_BYTES && raw.toByteArray().size <= MAX_BYTES) { "个人词典超过 16 MiB" }
        val snapshot = Json.decodeFromString<Snapshot>(raw)
        val entries = snapshot.entries.map { row ->
            row.copy(weight = row.weight.coerceIn(UserDictStore.MIN_WEIGHT, UserDictStore.MAX_WEIGHT),
                position = row.position?.takeIf { row.code.isNotEmpty() && it in 1..99 },
                translation = TranslationTerms.normalize(row.translation))
        }
        val keys = entries.mapTo(hashSetOf()) { it.key }
        val batches = snapshot.batches.mapNotNull { batch ->
            val active = batch.keys.filter(keys::contains).distinct()
            if (active.isEmpty()) null else batch.copy(keys = active)
        }
        val clean = if (entries == snapshot.entries && batches == snapshot.batches) raw else
            Json.encodeToString(Snapshot.serializer(), snapshot.copy(entries = entries, batches = batches))
        return try {
            if (validate(clean)) clean.toByteArray() else null
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("个人词典或导入批次校验失败", e)
        }
    }

    fun validate(raw: String): Boolean {
        require(raw.length <= MAX_BYTES && raw.toByteArray().size <= MAX_BYTES)
        val snapshot = Json.decodeFromString<Snapshot>(raw)
        require(snapshot.version in 1..UserDictStore.VERSION)
        val keys = HashSet<UserDictKey>()
        for (entry in snapshot.entries) {
            require(keys.add(entry.key))
            if (entry.code.isEmpty()) UserDictStore.validateWord(entry.word)
            else require(UserDictStore.validateFields(entry) == null)
            require(entry.word == UserDictStore.normalizeWord(entry.word))
            require(entry.code == UserDictStore.validateCode(entry.code))
            require(entry.weight in UserDictStore.MIN_WEIGHT..UserDictStore.MAX_WEIGHT)
            require(entry.position == null || (entry.code.isNotEmpty() && entry.position in 1..99))
            require(TranslationTerms.normalize(entry.translation) == entry.translation)
        }
        val terms = HashSet<UserDictKey>()
        for (entry in snapshot.phraseTerms) {
            require(entry.word.isNotBlank() && entry.word.length <= 1024 && entry.word.none(Char::isISOControl))
            require(entry.code.isNotBlank() && entry.code.length <= 128 && entry.code.none(Char::isISOControl))
            require(entry.translation.isNotEmpty() && TranslationTerms.normalize(entry.translation) == entry.translation)
            require(terms.add(entry.key))
        }
        val ids = HashSet<String>()
        for (batch in snapshot.batches) {
            require(ids.add(batch.id) && batch.id == java.util.UUID.fromString(batch.id).toString())
            require(batch.name.length <= 160 && batch.name.none(Char::isISOControl) && batch.createdAt >= 0)
            require(batch.keys.isNotEmpty() && batch.keys.toSet().size == batch.keys.size && keys.containsAll(batch.keys))
        }
        return keys.isNotEmpty() || terms.isNotEmpty()
    }
}
