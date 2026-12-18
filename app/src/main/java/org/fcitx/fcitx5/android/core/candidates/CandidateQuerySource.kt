/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.core.candidates

/**
 * Where a [CandidateHit] came from. The order of the constants is the merge priority:
 * an engine page always wins over a local table, a table always wins over a personal
 * learning record, and emoji come last.
 *
 * [defaultPriority] is the numeric form of that order. Lower numbers are more important;
 * [UnifiedCandidateSource] sorts on it and keeps the more important hit when two sources
 * produce the same text.
 */
internal enum class CandidateKind(val defaultPriority: Int) {
    /** libime engine page (26-key, or nine-key when the engine has something to say). */
    ENGINE(0),

    /** Nine-key local dictionary / index / full-pinyin scan. */
    NINEKEY_TABLE(1),

    /** Horizontal (26-key) pinyin table scan. */
    HORIZONTAL_TABLE(2),

    /** Personal learning records ([UserCandidateRanker]). */
    LEARNING(3),

    /** Address book / contact names. */
    CONTACT(4),

    /** Clipboard history. */
    CLIPBOARD(5),

    /** Emoji / kaomoji shorthand. */
    EMOJI(6),
}

/**
 * One candidate produced by a [CandidateQuerySource].
 *
 * @param text what gets committed
 * @param kind which kind of source produced it
 * @param priority merge priority; lower wins. Defaults to [CandidateKind.defaultPriority],
 *   a source may override it to demote itself below its kind (e.g. a stale cache)
 * @param source the source's stable name, kept for diagnostics and for the "where did this
 *   candidate come from" row in the strip's debug overlay
 */
internal data class CandidateHit(
    val text: String,
    val kind: CandidateKind,
    val priority: Int = kind.defaultPriority,
    val source: String = kind.name,
)

/**
 * One way of producing candidates for the current composition.
 *
 * The point of the interface is that UI no longer branches on "nine-key or not": the strip and
 * the expanded window ask the session, and the session asks a list of sources. A source must be
 * pure with respect to the session state it is given – it must not read or write
 * [NineKeyLocalCandidates] or the editor cursor on its own.
 *
 * ## Unified entry point (三.3)
 *
 * Sources are queried through [UnifiedCandidateSource], which merges them by
 * [CandidateKind] priority and drops duplicate text. A caller that owns several sources only
 * needs three lines:
 *
 * ```
 * val unified = UnifiedCandidateSource(listOf(nineKeySource, learningSource, clipboardSource))
 * val hits = unified.query(NineKeyLocalCandidates.code().orEmpty(), 32)
 * hits.forEach { session.append(it.text) }
 * ```
 *
 * The [query] overload that takes `code`/`preedit` is the legacy shape and is kept only for
 * [NineKeyLocalQuerySource] because the expanded window still calls it directly.
 */
internal interface CandidateQuerySource {

    /** Which kind of candidate this source produces. */
    val kind: CandidateKind

    /** Stable name used in [CandidateHit.source]; defaults to the kind name. */
    val source: String get() = kind.name

    /** Merge priority of this source; lower wins. */
    val priority: Int get() = kind.defaultPriority

    /**
     * Query the source.
     *
     * @param prefix what the user typed (digits for nine-key, letters for pinyin, raw text
     *   for clipboard/contact lookups). Empty means "nothing typed" and must return an empty
     *   list – a source must never dump its whole table for an empty prefix.
     * @param limit maximum number of hits the caller wants back; `<= 0` returns empty
     * @return hits in this source's own order, already capped at [limit]
     */
    fun query(prefix: String, limit: Int): List<CandidateHit>
}
