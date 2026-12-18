/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.dict

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

/** Reasons a personal dictionary operation can be rejected; surfaced to the UI as `Result`. */
enum class UserDictError {
    EMPTY_WORD,
    WORD_TOO_LONG,
    ILLEGAL_WORD,
    ILLEGAL_CODE,
    DUPLICATE_WORD,
    WORD_NOT_FOUND,
    WEIGHT_OUT_OF_RANGE,
}

/**
 * Thrown inside [UserDictStore] and immediately converted to a failed `Result`.
 *
 * A fresh instance per rejection (instead of a shared singleton exception) keeps the failure
 * objects independent and comparable by [error].
 */
class UserDictException(val error: UserDictError) : Exception(error.name)

/**
 * Outcome of [UserDictStore.importEntries].
 *
 * - [imported] are the rows that were written, in input order;
 * - [skipped] are rows rejected by [UserDictValidation] or by the word/code uniqueness rule;
 * - [legacySkipped] are rows that failed the store's letter, pinyin character, or weight rules.
 *
 * The two rejection lists are kept apart so the importer can show one "skipped N" number together
 * with a reason breakdown without pretending the storage gate is part of the kernel.
 */
data class UserDictImportResult(
    val imported: List<UserDictEntry>,
    val skipped: List<Pair<UserDictEntry, UserDictValidationError>>,
    val legacySkipped: List<Pair<UserDictEntry, UserDictError>>,
) {
    val skippedCount: Int get() = skipped.size + legacySkipped.size
}

/**
 * G24: the writable, user-curated half of the personal dictionary.
 *
 * Entries are validated on the way in — a word is 1..[MAX_WORD_LENGTH] code points of Chinese or
 * letters, the optional code is `a-z` only and the weight stays inside [MIN_WEIGHT]..[MAX_WEIGHT].
 * A normalized word/code pair may appear once. [upsert] replaces only that pair.
 *
 * All state is kept in memory after the first access and written through on every mutation, so
 * reads are cheap. The class is thread safe: mutations take a lock and the payload is a single
 * JSON string, therefore a torn write is impossible.
 */
class UserDictStore(
    private val storage: UserDictStorage,
) {

    private val lock = Any()
    private var loaded = false
    private var batches = emptyList<StoredBatch>()
    private val entries = LinkedHashMap<UserDictKey, UserDictEntry>()

    // A shortcut with punctuation may live exclusively in Fcitx. Store its translation
    // beside curated entries without inventing a ranking weight or changing the engine file.
    private val phraseTerms = linkedMapOf<UserDictKey, UserDictEntry>()

    internal fun phraseTranslations(): Map<UserDictKey, String> = synchronized(lock) {
        ensureLoadedLocked()
        phraseTerms.mapValues { it.value.translation }
    }

    internal fun translationEntries(): List<UserDictEntry> = synchronized(lock) {
        ensureLoadedLocked()
        entries.values.filter { it.translation.isNotEmpty() } + phraseTerms.values
    }

    internal fun changePhraseTranslation(old: UserDictKey?, key: UserDictKey, value: String) = synchronized(lock) {
        ensureLoadedLocked()
        val term = TranslationTerms.normalize(value)
        val removed = old?.let { phraseTerms.remove(it) }
        if (term.isNotEmpty()) phraseTerms[key] = UserDictEntry(key.word, key.code, translation = term)
        if (removed != null || term.isNotEmpty()) persistLocked()
    }

    /** Curated entries, highest weight first, then word and code. */
    fun entries(): List<UserDictEntry> = synchronized(lock) {
        ensureLoadedLocked()
        entries.values.sortedWith(ORDER)
    }

    fun find(word: String): UserDictEntry? = synchronized(lock) {
        ensureLoadedLocked()
        findPreferredLocked(normalizeWord(word))
    }

    fun find(word: String, code: String): UserDictEntry? = synchronized(lock) {
        ensureLoadedLocked()
        entries[UserDictKey.of(word, code)]
    }

    fun size(): Int = synchronized(lock) {
        ensureLoadedLocked()
        entries.size
    }

    fun isEmpty(): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        entries.isEmpty()
    }

    /** Adds a new entry, rejecting a pair that is already curated. */
    fun add(
        word: String,
        code: String = "",
        weight: Int = DEFAULT_WEIGHT,
        translation: String = "",
        position: Int? = null,
    ): Result<UserDictEntry> = synchronized(lock) {
        ensureLoadedLocked()
        rejected {
            val requested = buildEntry(word, code, weight, translation, position)
            val entry = resolvePosition(requested, requested.key)
            if (entries.containsKey(entry.key)) {
                if (batches.none { entry.key in it.keys }) throw UserDictException(UserDictError.DUPLICATE_WORD)
                unbatch(entry.key)
            }
            entries[entry.key] = entry
            persistLocked()
            entry
        }
    }

    /**
     * Adds the entry or replaces the existing one with the same word and code.
     *
     * Used when the weight of a learned-only word is edited: the word is promoted to a curated
     * entry and the explicit weight has to win over the learned one.
     */
    fun upsert(
        word: String,
        code: String = "",
        weight: Int = DEFAULT_WEIGHT,
    ): Result<UserDictEntry> = synchronized(lock) {
        ensureLoadedLocked()
        rejected {
            val key = UserDictKey.of(word, code)
            val entry = buildEntry(word, code, weight, entries[key]?.translation.orEmpty(), entries[key]?.position)
            unbatch(key)
            entries[entry.key] = entry
            persistLocked()
            entry
        }
    }

    /**
     * E6: writes a batch of imported rows after validating the whole batch first.
     *
     * A row claims its word/code pair after all field, character and weight checks pass. After every
     * decision is known, the accepted rows are written as one payload before updating the map.
     *
     * If a pair already exists, skip the duplicate and preserve its current weight.
     */
    fun importEntries(toImport: List<UserDictEntry>, batchName: String = ""): UserDictImportResult = synchronized(lock) {
        ensureLoadedLocked()
        val accepted = ArrayList<UserDictEntry>(toImport.size)
        val skipped = ArrayList<Pair<UserDictEntry, UserDictValidationError>>()
        val legacySkipped = ArrayList<Pair<UserDictEntry, UserDictError>>()
        val claimedPairs = HashSet(entries.keys)
        val occupied by lazy(LazyThreadSafetyMode.NONE) { occupiedPositions() }
        val previousImports = batches.flatMapTo(hashSetOf()) { it.keys }
        val members = linkedSetOf<UserDictKey>()
        toImport.forEach { candidate ->
            val error = validateFields(candidate)
            if (error != null) {
                skipped += candidate to error
                return@forEach
            }
            val entry = try {
                buildEntry(candidate.word, candidate.code, candidate.weight, candidate.translation, candidate.position)
            } catch (e: UserDictException) {
                legacySkipped += candidate to e.error
                return@forEach
            }
            // Multiple import files can own one pair. A manual (or pre-migration)
            // row never becomes removable just because a later file mentions it.
            if (entry.key in previousImports) members.add(entry.key)
            if (!claimedPairs.add(entry.key)) {
                skipped += candidate to UserDictValidationError.DuplicateEntry(entry.word, entry.code)
                return@forEach
            }
            members.add(entry.key)
            accepted += if (entry.position == null) entry else claimPosition(entry, occupied)
        }
        if (members.isNotEmpty()) {
            val batch = StoredBatch(java.util.UUID.randomUUID().toString(), batchName.trim().take(160),
                System.currentTimeMillis(), members.toList())
            val revised = batches + batch
            val payload = payload(entries.values + accepted).copy(batches = revised)
            storage.write(JSON.encodeToString(Payload.serializer(), payload))
            batches = revised
            accepted.forEach { entries[it.key] = it }
        }
        UserDictImportResult(imported = accepted, skipped = skipped, legacySkipped = legacySkipped)
    }

    internal fun batchMembership(): Map<UserDictKey, String> = synchronized(lock) {
        ensureLoadedLocked()
        buildMap { batches.forEach { batch -> batch.keys.forEach { put(it, batch.id) } } }
    }

    fun importBatches(): List<UserDictBatch> = synchronized(lock) {
        ensureLoadedLocked()
        batches.asReversed().map { UserDictBatch(it.id, it.name, it.createdAt, it.keys.size) }
    }

    internal fun removeBatch(id: String): Set<UserDictKey> = synchronized(lock) {
        ensureLoadedLocked()
        val batch = batches.firstOrNull { it.id == id } ?: return@synchronized emptySet()
        val retained = batches.filterNot { it.id == id }
        val removed = batch.keys.toSet() - retained.flatMapTo(hashSetOf()) { it.keys }
        val revised = payload(entries.values.filterNot { it.key in removed }).copy(batches = retained)
        storage.write(JSON.encodeToString(Payload.serializer(), revised))
        batches = retained
        removed.forEach(entries::remove)
        removed
    }

    /** Explicit edits promote an imported entry to manual ownership. */
    private fun unbatch(key: UserDictKey) {
        batches = batches.mapNotNull { batch ->
            if (key !in batch.keys) batch else batch.copy(keys = batch.keys - key).takeIf { it.keys.isNotEmpty() }
        }
    }

    fun updateWeight(word: String, weight: Int): Result<UserDictEntry> = synchronized(lock) {
        ensureLoadedLocked()
        updateWeightLocked(findPreferredLocked(normalizeWord(word)), weight)
    }

    fun updateWeight(word: String, code: String, weight: Int): Result<UserDictEntry> = synchronized(lock) {
        ensureLoadedLocked()
        updateWeightLocked(entries[UserDictKey.of(word, code)], weight)
    }

    private fun updateWeightLocked(entry: UserDictEntry?, weight: Int): Result<UserDictEntry> = rejected {
        validateWeight(weight)
        val updated = entry?.copy(weight = weight) ?: throw UserDictException(UserDictError.WORD_NOT_FOUND)
        unbatch(updated.key)
        entries[updated.key] = updated
        persistLocked()
        updated
    }

    private fun findPreferredLocked(word: String): UserDictEntry? =
        entries.values.asSequence().filter { it.word == word }.minWithOrNull(ORDER)

    /** Removes only the selected pronunciation. */
    fun remove(word: String, code: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val key = UserDictKey.of(word, code)
        val removed = entries.remove(key) != null
        if (removed) unbatch(key)
        if (removed) persistLocked()
        removed
    }

    /** Removes all curated pronunciations for an explicit whole-word operation. */
    fun remove(word: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val normalized = normalizeWord(word)
        entries.keys.filter { it.word == normalized }.forEach(::unbatch)
        val removed = entries.keys.removeAll { it.word == normalized }
        if (removed) persistLocked()
        removed
    }

    fun clear() = synchronized(lock) {
        ensureLoadedLocked()
        if (entries.isEmpty()) return@synchronized
        entries.clear()
        batches = emptyList()
        persistLocked()
    }

    // Keep the earlier owner's slot. Exhausting slots through 99 falls back to
    // natural ranking rather than moving a later word ahead of its requested rank.
    private fun occupiedPositions(except: UserDictKey? = null): MutableMap<String, java.util.BitSet> {
        val occupied = mutableMapOf<String, java.util.BitSet>()
        for ((key, row) in entries) {
            val position = row.position ?: continue
            if (key != except) occupied.getOrPut(key.code) { java.util.BitSet() }.set(position)
        }
        return occupied
    }

    private fun claimPosition(entry: UserDictEntry, occupied: MutableMap<String, java.util.BitSet>): UserDictEntry {
        val requested = entry.position ?: return entry
        val slots = occupied.getOrPut(entry.code) { java.util.BitSet() }
        val slot = slots.nextClearBit(requested).takeIf { it <= MAX_WEIGHT }
        if (slot != null) slots.set(slot)
        return if (slot == requested) entry else entry.copy(position = slot)
    }

    private fun resolvePosition(entry: UserDictEntry, except: UserDictKey): UserDictEntry =
        if (entry.position == null) entry else claimPosition(entry, occupiedPositions(except))

    private fun buildEntry(
        word: String, code: String, weight: Int, translation: String, position: Int? = null,
    ): UserDictEntry {
        val normalizedCode = validateCode(code)
        val normalizedWord = validatePhrase(word, normalizedCode)
        validateWeight(weight)
        if (position != null) {
            validateWeight(position)
            if (normalizedCode.isEmpty()) throw UserDictException(UserDictError.ILLEGAL_CODE)
        }
        return UserDictEntry(normalizedWord, normalizedCode, weight, TranslationTerms.normalize(translation), position)
    }

    /** Rename one pair in one preferences transaction. A failed write leaves the previous map intact. */
    internal fun replacePair(
        old: UserDictKey, learnedOnly: Boolean, word: String, code: String, weight: Int,
        translation: String? = null, position: Int? = null, migratePhrase: Boolean = false,
    ): UserDictEntry = synchronized(lock) {
        ensureLoadedLocked()
        if (!learnedOnly && old !in entries) throw UserDictException(UserDictError.WORD_NOT_FOUND)
        val requested = buildEntry(word, code, weight, translation ?: entries[old]?.translation.orEmpty(), position)
        val entry = resolvePosition(requested, old)
        if (entry.key != old && entry.key in entries) throw UserDictException(UserDictError.DUPLICATE_WORD)
        if (migratePhrase && old in entries) throw UserDictException(UserDictError.DUPLICATE_WORD)
        if (migratePhrase) phraseTerms.remove(old)
        unbatch(old)
        entries.remove(old)
        entries[entry.key] = entry
        persistLocked()
        entry
    }

    private fun payload(rows: List<UserDictEntry>) = Payload(entries = rows, phraseTerms = phraseTerms.values.toList(), batches = batches)

    private fun persistLocked() {
        try {
            storage.write(JSON.encodeToString(Payload.serializer(), payload(entries.values.toList())))
        } catch (failure: Exception) {
            entries.clear()
            phraseTerms.clear()
            batches = emptyList()
            loaded = false
            throw failure
        }
    }
    private fun ensureLoadedLocked() {
        if (loaded) return
        // A transient storage error must not turn a populated dictionary into an empty one.
        val raw = storage.read()
        loaded = true
        if (raw.isNullOrBlank()) return
        val payload = runCatching { JSON.decodeFromString(Payload.serializer(), raw) }.getOrNull()
            ?: return
        payload.phraseTerms.forEach { stored ->
            val value = TranslationTerms.normalize(stored.translation)
            if (value.isNotEmpty() && stored.word.isNotBlank() && stored.code.isNotBlank()) {
                phraseTerms[stored.key] = stored.copy(translation = value)
            }
        }
        payload.entries.forEach { stored ->
            // Skip rows written by a future version with a rule this build does not know about;
            // a broken row must not take the whole dictionary down.
            val code = runCatching { validateCode(stored.code) }.getOrNull() ?: ""
            val word = runCatching { validatePhrase(stored.word, code) }.getOrNull() ?: return@forEach
            val entry = UserDictEntry(
                word = word,
                code = code,
                weight = stored.weight.coerceIn(MIN_WEIGHT, MAX_WEIGHT),
                translation = TranslationTerms.normalize(stored.translation),
                position = stored.position?.takeIf { code.isNotEmpty() && it in 1..99 },
            )
            entries[entry.key] = entry
        }
        batches = payload.batches.distinctBy { it.id }.mapNotNull { batch ->
            val keys = batch.keys.filter(entries::containsKey).distinct()
            if (keys.isEmpty()) null else batch.copy(keys = keys)
        }
    }

    companion object {

        const val MAX_WORD_LENGTH = 32
        const val MAX_CODE_LENGTH = 32
        const val MIN_WEIGHT = 1
        const val MAX_WEIGHT = 99
        const val DEFAULT_WEIGHT = 10
        const val VERSION = 2
        const val MAX_PHRASE_LENGTH = 512

        internal fun validateFields(entry: UserDictEntry): UserDictValidationError? =
            UserDictValidation.validateFields(entry, if (entry.code.isBlank()) MAX_WORD_LENGTH else MAX_PHRASE_LENGTH)

        // Uncoded words retain the legacy letter-only restrictions. Shortcuts are
        // literal text supplied to the editor, never Fcitx commands or templates.
        private fun validatePhrase(raw: String, code: String): String {
            if (code.isBlank()) return validateWord(raw)
            val text = normalizeWord(raw)
            if (text.isEmpty()) throw UserDictException(UserDictError.EMPTY_WORD)
            if (text.codePointCount(0, text.length) > MAX_PHRASE_LENGTH) throw UserDictException(UserDictError.WORD_TOO_LONG)
            if (text.any(Char::isISOControl)) throw UserDictException(UserDictError.ILLEGAL_WORD)
            return text
        }

        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private val ORDER =
            compareByDescending<UserDictEntry> { it.weight }.thenBy { it.word }.thenBy { it.code }

        fun normalizeWord(raw: String): String = raw.trim()

        fun normalizeCode(raw: String): String = raw.trim().lowercase(Locale.ROOT)

        fun validateWeight(weight: Int) {
            if (weight < MIN_WEIGHT || weight > MAX_WEIGHT) {
                throw UserDictException(UserDictError.WEIGHT_OUT_OF_RANGE)
            }
        }

        /** A word is 1..[MAX_WORD_LENGTH] code points, each of them Chinese or a letter. */
        fun validateWord(raw: String): String {
            val word = normalizeWord(raw)
            if (word.isEmpty()) throw UserDictException(UserDictError.EMPTY_WORD)
            if (word.codePointCount(0, word.length) > MAX_WORD_LENGTH) {
                throw UserDictException(UserDictError.WORD_TOO_LONG)
            }
            var index = 0
            while (index < word.length) {
                val codePoint = word.codePointAt(index)
                if (!Character.isLetter(codePoint)) {
                    throw UserDictException(UserDictError.ILLEGAL_WORD)
                }
                index += Character.charCount(codePoint)
            }
            return word
        }

        /** The optional pinyin code may only contain `a-z` (input is lowercased first). */
        fun validateCode(raw: String): String {
            val code = normalizeCode(raw)
            if (code.isEmpty()) return ""
            if (code.length > MAX_CODE_LENGTH) throw UserDictException(UserDictError.ILLEGAL_CODE)
            if (code.any { it < 'a' || it > 'z' }) {
                throw UserDictException(UserDictError.ILLEGAL_CODE)
            }
            return code
        }

        private inline fun <T> rejected(block: () -> T): Result<T> = try {
            Result.success(block())
        } catch (e: UserDictException) {
            Result.failure(e)
        }
    }
}

/** On-disk payload of [UserDictStore]; a single JSON object inside one preference value. */
@Serializable
private data class Payload(
    val version: Int = UserDictStore.VERSION,
    val entries: List<UserDictEntry> = emptyList(),
    val phraseTerms: List<UserDictEntry> = emptyList(),
    val batches: List<StoredBatch> = emptyList(),
)

@Serializable
private data class StoredBatch(
    val id: String,
    val name: String,
    val createdAt: Long,
    val keys: List<UserDictKey>,
)
