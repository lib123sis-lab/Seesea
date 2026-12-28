/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.fcitx.fcitx5.android.input.candidates.PinyinSpill

import androidx.paging.PagingSource
import androidx.paging.PagingState
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.input.candidates.ExpandedSuperset
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import timber.log.Timber

/**
 * A2：展开窗的引擎候选翻页不再被 `total` 截断。
 *
 * 引擎上报的候选总数在长 run 里可能偏小（本地候选/联想词不计数），旧的
 * 分页实现 在 `startIndex + pageSize + 1 >= total` 时就返回 null，
 * 用户滚到 total 附近便再也翻不出新候选。这里以“本页是否装满”作为继续条件：
 * 只要引擎还返回整页，就允许继续请求；返回短页即表示到底。
 *
 * D4：`preeditOverride` 让窗口第一次打开就按“剩余码”取候选。引擎的 `getCandidates`
 * 只有 offset/limit，没有 preedit 参数；`sentenceCandidates(query)` 是原生的只读查询
 * （不改 live preedit、不写学习），因此用它在本地分页，避免出现「候选shu chu 却给出
 * 候选输出」这种整串结果。这条路径会在第一页就把过滤后的真实条数发布给
 * [ExpandedPageState]，页码分母因此等于下拉里真正渲染的格数。
 *
 * m02745: the strip snapshot is pinned at the front of the first page. The pin was previously
 * dropped by two bugs: every pinned text was also placed in [pinnedSeen] and then skipped, and a
 * full engine page consumed the whole page capacity so `take(pageSize)` cut the pins away. Pins are
 * now inserted unconditionally, the engine rows are deduplicated against them, and the first
 * engine page is shortened so its cursor advances by exactly the rows that were rendered.
 */
class UnboundedCandidatesPagingSource(
    private val fcitx: FcitxConnection,
    private val offset: Int,
    private val preeditOverride: String? = null,
    private val shownTexts: Set<String> = emptySet(),
    /** The strip's ranked chips, in display order. They are shown first so the grid is a
     *  superset of the bar instead of a copy that skips the injected phrase/emoji entries. */
    private val pinnedTexts: List<String> = emptyList(),
    private val pinnedIndices: List<Int> = emptyList(),
    /** C: a pinyin composition is active, so numeric literals and latin spill must not enter
     *  the grid (`9,898`, `hangzhou`, `han`). The strip owns its own filtering. */
    private val chineseComposition: Boolean = false,
    /** M-32: left column's 「单字」 filter. Only single-codepoint entries reach the grid. */
    private val singleCharOnly: Boolean = false,
    private val liveReading: String = "",
    private val focusedChoices: List<String> = emptyList(),
    private val continuation: String? = null,
    private val rejectComposition: ((String) -> Boolean)? = null,
    private val deferComposition: ((String) -> Boolean)? = null,
) : PagingSource<Int, CandidateEntry>() {

    // The live native page bypasses the strip snapshot when editing a syllable.
    // Reject only known double mismatches, keeping native indices and polyphonic hits.
    private val readings = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
    private val normalized = org.fcitx.fcitx5.android.data.lexicon.canonicalPinyin(liveReading)
    private val fullMatches = readings.exactWords(normalized)
    private val exact = fullMatches.filter { it.length == 2 }
    private val firstSyllable by lazy {
        fullMatches.mapNotNull { readings.readingOf(it, normalized)?.substringBefore(' ') }
            .distinct().singleOrNull()?.takeIf { it.length in 2 until normalized.length }
            ?.let { org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.exactCharactersIfReady(it) }
            .orEmpty().toSet()
    }
    private val literal = if (liveReading.length in 2..6 && liveReading.all { it in 'a'..'z' })
        org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.exactCharactersIfReady(liveReading).orEmpty()
        else emptyList()
    private val split = exact.firstOrNull()?.let { readings.readingOf(it, normalized) }
    private val firstChars = split?.let {
        org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.exactCharactersIfReady(it.substringBefore(' '))
    }.orEmpty()
    private val lastChars = split?.let {
        org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.exactCharactersIfReady(it.substringAfter(' '))
    }.orEmpty()

    private fun mismatchedReading(word: String): Boolean {
        if (PinyinSpill.matches(word, liveReading)) return true
        if (literal.isNotEmpty() && word.isNotEmpty() && word.all { it in '㐀'..'鿿' }) {
            if (word.length == 1) return word !in literal
            return word !in exact && org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon.current()
                ?.full?.pinyinOf(word)?.replace("'", "") != liveReading
        }
        if (chineseComposition && !singleCharOnly && focusedChoices.isEmpty() && rejectComposition != null &&
            literal.isEmpty() && word.length == 1 && word[0] in '㐀'..'鿿' && firstSyllable.isNotEmpty() &&
            word !in firstSyllable && fullMatches.none { it.startsWith(word) }) {
            val known = org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.primarySyllables(word)
            if (known != null && !normalized.startsWith(known)) return true
        }
        if (word.length != 2 || firstChars.isEmpty() || lastChars.isEmpty() ||
            word.any { it !in '一'..'鿿' } || word in exact ||
            word[0].toString() in firstChars && word[1].toString() in lastChars) return false
        val found = org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.readingOf(word)
        return found != null && found != liveReading
    }

    private var focusedEntries: List<CandidateEntry>? = null
    // A single paging generation owns the ticket space. Do not read the same
    // native offsets twice or share the pool with a new composition.
    private var focusPool: List<String>? = null

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, CandidateEntry> {
        val pageSize = params.loadSize
        val firstPage = params.key == null
        val override = preeditOverride?.takeIf { it.isNotBlank() }
        // Look up real engine indices only on explicit segment taps. Keep the two hits
        // pinned in this paging generation so subsequent pages cannot duplicate them.
        // A partial selection can publish the new reading before the strip replaces
        // the previous batch. Keep its matching single characters, never old phrases.
        val exactRemainder = override?.takeIf { chineseComposition && it.length in 2..6 }
            ?.let { org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.exactCharactersIfReady(it) }
            ?.takeIf { it.isNotEmpty() }
        val pinned = if (focusedChoices.isEmpty()) {
            val entries = pinnedEntries()
            if (exactRemainder == null) entries else entries.filter { it.text in exactRemainder }
        } else {
            if (focusedEntries == null) {
                val pool = try {
                    fcitx.runOnReady { getCandidates(0, 192) }.asList().also { focusPool = it }
                } catch (t: Throwable) {
                    return LoadResult.Error(t)
                }
                focusedEntries = FocusedOptions.select(pool, focusedChoices, ::shouldSkip)
                    .map { CandidateEntry(it, pool[it]) }
            }
            focusedEntries.orEmpty()
        }
        // Native tickets consume the first syllable. Never append them to an
        // explicit non-initial edit, which replaces just the highlighted character.
        if (pinnedIndices.any(FocusedOptions::isEdit)) {
            val edits = pinned.filter { FocusedOptions.isEdit(it.index) }
            val start = (params.key ?: 0).coerceIn(0, edits.size)
            val end = minOf(edits.size, start + pageSize)
            ExpandedPageState.publishTotalItems(edits.size)
            return LoadResult.Page(
                data = edits.subList(start, end),
                prevKey = if (start == 0) null else maxOf(0, start - pageSize),
                nextKey = if (end == edits.size) null else end
            )
        }
        val pinnedSet = pinned.mapTo(HashSet(pinned.size * 2 + 1)) { it.text }
        val pinnedHead = pinned.filterNot { ExpandedSuperset.isEmojiText(it.text) }
        val pinnedTail = pinned.filter { ExpandedSuperset.isEmojiText(it.text) }

        if (override != null) {
            // The remainder query returns one flat list; filter it once so both the page slice
            // and the published denominator describe what the grid can really show.
            val all = try {
                fcitx.runOnReady { sentenceCandidates(override) }
            } catch (t: Throwable) {
                return LoadResult.Error(t)
            }
            val filtered = all.mapIndexedNotNull { index, text ->
                if (shouldSkip(text) || rejectComposition?.invoke(text) == true) null
                else CandidateEntry(index, text)
            }.let { entries ->
                if (entries.any { ExpandedDedup.hasCjk(it.text) }) {
                    entries.filterNot { ExpandedDedup.isPureLatin(it.text) }
                } else {
                    entries
                }
            }.let { entries ->
                // C: inside a Chinese composition, digit literals (`9,898`) and latin spill
                // (`hangzhou`, `han`) take cells away from the candidate words.
                if (chineseComposition) {
                    entries.filterNot {
                        ExpandedDedup.isNumericLike(it.text) || ExpandedDedup.isPureLatin(it.text)
                    }
                } else {
                    entries
                }
            }
            val extraChars = if (chineseComposition) {
                ExpandedSyllableChars.charsForQuery(override).filterNot { it in pinnedSet || shouldSkip(it) }
            } else {
                emptyList()
            }
            val engine = filtered.filterNot { it.text in pinnedSet }
                .let { rows ->
                    // m0333: a complete remainder syllable also contributes its common single
                    // characters (铃 under ling); they sit after same-code words and before the
                    // engine's rare-character rows. Pinned strip chips keep their cells.
                    if (extraChars.isNotEmpty()) {
                        ExpandedSyllableChars.merge(engine = rows, chars = extraChars)
                    } else {
                        rows
                    }
                }.let { rows ->
                    // Apply the same weak-boundary rule before slicing pages, preserving tickets.
                    val defer = deferComposition
                    if (defer == null) rows else {
                        val (strong, weak) = rows.partition { it.text.length == 1 || !defer(it.text) }
                        strong + weak
                    }
                }.let { rows ->
                    // Keep the original ticket and pagination order, even on later pages.
                    val at = if (continuation == null) -1 else rows.indexOfFirst { it.text == continuation }
                    if (at <= 0) rows else rows.toMutableList().apply { add(0, removeAt(at)) }
                }
            val safeStart = (params.key ?: 0).coerceIn(0, engine.size)
            val budget = if (firstPage) (pageSize - pinned.size).coerceAtLeast(1) else pageSize
            val rows = engine.subList(safeStart, (safeStart + budget).coerceAtMost(engine.size))
                .map { CandidateEntry(it.index, it.text) }
            val page = if (firstPage) pinnedHead + rows + pinnedTail else rows
            ExpandedPageState.publishTotalItems(pinned.size + engine.size)
            Timber.d(
                "unbounded override=%s size=%d filtered=%d pinned=%d chars=%d",
                override, all.size, engine.size, pinned.size, extraChars.size,
            )
            val prevKey = if (safeStart > 0) (safeStart - budget).coerceAtLeast(0) else null
            val nextKey = if (safeStart + budget < engine.size) safeStart + budget else null
            return LoadResult.Page(balance(page), prevKey, nextKey)
        }

        // D4-C: after the filters a whole engine page can vanish (`committedWord` drops every
        // longer re-spelling). Skipping such pages here keeps the grid free of blank rows.
        var loadStart = params.key ?: offset
        var engineBudget = if (firstPage) (pageSize - pinned.size).coerceAtLeast(1) else pageSize
        var skipped = 0
        while (true) {
            val candidates = try {
                val snapshot = focusPool
                if (snapshot != null && loadStart >= 0 && loadStart + engineBudget <= snapshot.size)
                    snapshot.subList(loadStart, loadStart + engineBudget)
                else fcitx.runOnReady { getCandidates(loadStart, engineBudget) }.asList()
            } catch (t: Throwable) {
                return LoadResult.Error(t)
            }
            val rawEntries = candidates.mapIndexedNotNull { indexInPage, text ->
                if (shouldSkip(text) || rejectComposition?.invoke(text) == true) null
                else CandidateEntry(loadStart + indexInPage, text)
            }
            // D4: inside a Chinese composition the engine also offers latin spill
            // (`hangzhou`/`hang`/`han` under `xian`). Those must not be interleaved with hanzi;
            // a run whose visible page is already all-latin keeps its candidates.
            val entries = if (rawEntries.any { ExpandedDedup.hasCjk(it.text) }) {
                rawEntries.filterNot { ExpandedDedup.isPureLatin(it.text) }
            } else {
                rawEntries
            }.filterNot { it.text in pinnedSet }.distinctBy { it.text }
                .let { rows ->
                    // C: see the override branch above.
                    if (chineseComposition) {
                        rows.filterNot {
                            ExpandedDedup.isNumericLike(it.text) || ExpandedDedup.isPureLatin(it.text)
                        }
                    } else {
                        rows
                    }
                }
            val nextKey = if (candidates.size < engineBudget) null else loadStart + engineBudget
            if (entries.isNotEmpty() || nextKey == null || skipped >= MAX_BLANK_PAGE_SKIPS) {
                val engineTotal =
                    if (nextKey == null) loadStart + entries.size else loadStart + engineBudget
                // The denominator counts the pinned strip rows plus the engine rows loaded so
                // far: the label can never promise rows the grid does not hold.
                ExpandedPageState.publishTotalItems(pinned.size + engineTotal)
                val head = if (firstPage) pinnedHead else emptyList()
                val tail = if (firstPage) pinnedTail else emptyList()
                val items = head + entries
                val order = deferComposition?.let { defer ->
                    org.fcitx.fcitx5.android.input.candidates.BackupPriority.order(items.size, { i ->
                        val id = items[i].index
                        id >= 0 || org.fcitx.fcitx5.android.input.candidates.horizontal.isCommonIndex(id)
                    }) { i -> defer(items[i].text) }
                }
                val rows = (order?.map { items[it] } ?: items) + tail
                val prevKey = if (loadStart > engineBudget) loadStart - engineBudget else null
                return LoadResult.Page(balance(rows), prevKey, nextKey)
            }
            loadStart = nextKey ?: break
            if (skipped == 0) engineBudget = pageSize
            skipped++
        }
        return LoadResult.Page(emptyList(), null, null)
    }

    private fun balance(rows: List<CandidateEntry>): List<CandidateEntry> {
        val ordered = if (!chineseComposition || singleCharOnly || focusedChoices.isNotEmpty() ||
            preeditOverride != null || normalized.length < 4 || fullMatches.isEmpty()) rows
        else rows.sortedBy {
            when {
                it.text in fullMatches -> 0
                it.text.length > 1 -> 1
                it.text in firstSyllable -> 2
                else -> 3
            }
        }
        val balanced = if (singleCharOnly || ordered.none { ExpandedDedup.hasCjk(it.text) }) ordered
            else ExpandedDedup.balance(ordered) { it.text }
        val target = continuation ?: return balanced
        val at = balanced.indexOfFirst { it.text == target }
        return if (at <= 0) balanced else balanced.toMutableList().apply { add(0, removeAt(at)) }
    }

    private fun pinnedEntries(): List<CandidateEntry> =
        pinnedTexts.mapIndexedNotNull { index, text ->
            if (text.isBlank() || PinyinSpill.matches(text, liveReading) || text in shownTexts || HiddenCandidates.isHidden(text) ||
                (pinnedIndices.getOrNull(index)?.let { it >= 0 } == true && rejectComposition?.invoke(text) == true) ||
                (singleCharOnly && !ExpandedSingleCharFilter.isSingleChar(text))
            ) {
                null
            } else {
                val original = pinnedIndices.getOrNull(index)
                val id = original?.takeIf { it >= 0 && preeditOverride.isNullOrBlank() } ?: ExpandedDedup.pinnedIndex(index, original)
                CandidateEntry(id, text)
            }
        }

    private fun shouldSkip(text: String): Boolean =
        HiddenCandidates.isHidden(text) ||
            ExpandedCandidateFilter.shouldHide(text) ||
            text in shownTexts || mismatchedReading(text) ||
            (singleCharOnly && !ExpandedSingleCharFilter.isSingleChar(text))

    override fun getRefreshKey(state: PagingState<Int, CandidateEntry>): Int? = null

    private companion object {
        /** At most this many consecutive empty pages are skipped before returning an empty one. */
        const val MAX_BLANK_PAGE_SKIPS = 4
    }
}
