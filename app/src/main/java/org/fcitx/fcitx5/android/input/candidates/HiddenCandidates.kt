/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.picker.PickerKeyPolicy

/**
 * Pure rules behind the per-word hide list. Kept free of Android types so the JVM tests can
 * exercise the encoding and the index remapping without an emulator.
 */
internal object HiddenCandidateRules {

    /** Unit separator: never part of a candidate word, unlike commas or newlines. */
    const val SEPARATOR: Char = '\u0001'

    /** A hard cap so a runaway list cannot bloat the preference file. */
    const val LIMIT = 2000

    fun decode(raw: String?): List<String> =
        raw.orEmpty().split(SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !PickerKeyPolicy.isDigit(it) }
            .distinct()

    fun encode(words: Collection<String>): String =
        words.map { it.trim() }
            .filter { it.isNotEmpty() && !PickerKeyPolicy.isDigit(it) }
            .distinct()
            .joinToString(SEPARATOR.toString())

    fun hide(words: List<String>, word: String): List<String> {
        val target = word.trim()
        if (target.isEmpty() || PickerKeyPolicy.isDigit(target) || target in words) return words
        val next = words + target
        return if (next.size > LIMIT) next.takeLast(LIMIT) else next
    }

    fun restore(words: List<String>, word: String): List<String> {
        val target = word.trim()
        return words.filter { it != target }
    }

    class Visible(val texts: Array<String>, val nativeIndices: IntArray)

    /** The same word policy applies to local nine-key lists and indexed native pages. */
    fun excluded(word: String, hidden: Set<String>, offensive: Boolean, suggestEmoji: Boolean) =
        word in hidden || OffensiveWords.blocks(word, offensive) || (!suggestEmoji && isFaceSuggestion(word))

    fun isFaceSuggestion(text: String): Boolean {
        if (KaomojiSuggestions.isFace(text)) return true
        if (text.isEmpty()) return false
        val first = text.codePointAt(0)
        if (text.last() == '\u20e3' && text.first() in "0123456789#*") return true
        if (first !in 0x1F000..0x1FAFF && first !in 0x2600..0x27BF && first != 0x2B50 && first != 0x2B55) return false
        var at = Character.charCount(first)
        while (at < text.length) {
            val cp = text.codePointAt(at)
            if (cp !in 0x1F000..0x1FAFF && cp !in 0x2600..0x27BF &&
                cp != 0xFE0F && cp != 0x200D && cp != 0x2B50 && cp != 0x2B55) return false
            at += Character.charCount(cp)
        }
        return true
    }

    /**
     * Drops hidden words while keeping the engine index of every surviving candidate.
     *
     * Positions in the strip and in the expanded window are display slots, but
     * `getCandidates(index, 1)` and `selectCandidate(index)` speak engine indexes; keeping the
     * mapping here is what lets a shifted list still commit the word the user tapped.
     */
    fun visible(
        candidates: Array<out String>,
        indices: IntArray,
        hidden: Set<String>,
        offensive: Boolean = false,
        suggestEmoji: Boolean = true
    ): Visible {
        require(candidates.size == indices.size) { "candidates and indices must be aligned" }
        val texts = ArrayList<String>(candidates.size)
        val native = IntArray(candidates.size)
        candidates.forEachIndexed { position, text ->
            if (text.isEmpty() || excluded(text, hidden, offensive, suggestEmoji)) return@forEachIndexed
            native[texts.size] = indices[position]
            texts.add(text)
        }
        return Visible(texts.toTypedArray(), if (texts.size == native.size) native else native.copyOf(texts.size))
    }
}

/**
 * Durable "forget this word" for candidates.
 *
 * The native `forget` candidate action only affects C2 learning counters, so a wired dictionary
 * word reappears immediately. The UI keeps its own hide list instead: hidden words are skipped
 * when rendering candidates and can be restored from the settings page.
 */
object HiddenCandidates {
    const val FILTER_KEY = org.fcitx.fcitx5.android.data.prefs.TypingPreferences.FILTER_KEY
    private const val LEGACY_BACKUP = "filter_offensive_backup"

    @Volatile private var filterEnabled = true
    @Volatile internal var suggestEmoji = true

    fun initialize(settings: android.content.SharedPreferences) {
        filterEnabled = settings.getBoolean(FILTER_KEY, true)
        // Old versions temporarily emptied the user's hidden words when the switch was off.
        val backup = settings.getString(LEGACY_BACKUP, null)
        val raw = pref.getValue()
        val cleaned = HiddenCandidateRules.encode(HiddenCandidateRules.decode(raw) + HiddenCandidateRules.decode(backup))
        if (cleaned != raw) pref.setValue(cleaned)
        if (backup != null) settings.edit().remove(LEGACY_BACKUP).apply()
    }

    fun setFilterEnabled(enabled: Boolean) {
        filterEnabled = enabled
    }

    internal val filteringEnabled: Boolean get() = filterEnabled

    fun excluded(): Set<String> = if (filterEnabled) current() + OffensiveWords.entries else current()


    @Volatile
    private var cachedRaw: String? = null

    @Volatile
    private var cachedWords: Set<String> = emptySet()

    private val pref
        get() = AppPrefs.getInstance().personal.hiddenCandidateWords

    private fun current(): Set<String> {
        val raw = pref.getValue()
        val local = cachedRaw
        if (raw == local) return cachedWords
        val words = HiddenCandidateRules.decode(raw).toSet()
        cachedWords = words
        cachedRaw = raw
        return words
    }

    fun all(): List<String> = HiddenCandidateRules.decode(pref.getValue())

    fun isEmpty(): Boolean = all().isEmpty()

    internal fun filterWords(words: List<String>): List<String> {
        val manual = current()
        val enabled = filterEnabled
        val emoji = suggestEmoji
        if (!enabled && manual.isEmpty() && emoji) return words
        fun exclude(word: String) = HiddenCandidateRules.excluded(word, manual, enabled, emoji)
        val index = words.indexOfFirst { exclude(it) }
        if (index < 0) return words
        return buildList {
            addAll(words.subList(0, index))
            for (i in index + 1 until words.size) {
                val word = words[i]
                if (!exclude(word)) add(word)
            }
        }
    }

    fun isHidden(word: String): Boolean =
        word.isNotEmpty() && HiddenCandidateRules.excluded(word, current(), filterEnabled, suggestEmoji)

    /** @return true when the word was not hidden before. */
    fun hide(word: String): Boolean {
        val words = all()
        val next = HiddenCandidateRules.hide(words, word)
        if (next == words) return false
        pref.setValue(HiddenCandidateRules.encode(next))
        return true
    }

    /** @return true when a hidden word was removed. */
    fun restore(word: String): Boolean {
        val words = all()
        val next = HiddenCandidateRules.restore(words, word)
        if (next == words) return false
        pref.setValue(HiddenCandidateRules.encode(next))
        return true
    }

    /** @return how many words were restored. */
    fun restoreAll(): Int {
        val count = all().size
        if (count > 0) pref.setValue("")
        return count
    }

    internal fun visible(candidates: Array<out String>): HiddenCandidateRules.Visible =
        HiddenCandidateRules.visible(
            candidates,
            IntArray(candidates.size) { it },
            current(), filterEnabled, suggestEmoji
        )

    internal fun visible(
        candidates: Array<out String>,
        indices: IntArray
    ): HiddenCandidateRules.Visible =
        HiddenCandidateRules.visible(candidates, indices, current(), filterEnabled, suggestEmoji)
}
