package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateRanker

/**
 * m02074 后续：26 键候选分层。
 *
 * 引擎只给一串文本，不知道哪条是整句、哪条是剩余段、哪条只是拉丁回显。候选条与下拉窗都需要
 * 一份确定的层次顺序：中文优先、拉丁/表情最后，同一条文本只出现一次。所有排序都走
 * [CandidateLayers.rank]，候选条与下拉窗不再各自 append 一遍。
 */
enum class Layer {
    /** 引擎给出的整句候选（一次上屏整串）。 */
    SENTENCE,

    /** 已上屏部分之后、剩余 preedit 对应的候选。 */
    REMAINDER,

    /** 只覆盖 preedit 前缀的候选（比整句短，但不是剩余段）。 */
    PREFIX,

    /** An assembled sentence offered after native words when there is an exact native sentence. */
    SENTENCE_FALLBACK,

    /** 简拼候选。 */
    ABBREV,

    /** 拼写/邻键纠错候选，仅建议。 */
    CORRECTION,

    /** 拉丁候选（英文回显、英文联想），排在所有中文之后。 */
    LATIN,

    /** 表情建议与 😊 入口，永远在最后。 */
    EMOJI,
}

/** One candidate with the layer it belongs to; [source] is for logs/tests only. */
data class Ranked(
    val text: String,
    val layer: Layer,
    val score: Double = 0.0,
    val source: String = "",
)

/**
 * m02387 B: drops candidates that spell the already-committed head again.
 *
 * After committing 候选 the engine may still return 候选输出/候选数出 for the leftover code
 * (shuchu). Those words contain the last committed Chinese segment while the remaining code does
 * not contain that segment's pinyin, so they must never reach the strip or the dropdown.
 */
internal object CandidateRemainderFilter {

    /**
     * @param candidate candidate text
     * @param committedText last committed Chinese segment (e.g. 候选); blank means "unknown"
     * @param committedCode pinyin that produced [committedText] (e.g. houxuan); may be blank
     * @param remainingCode pinyin still in the preedit (e.g. shuchu); blank means "no remainder"
     */
    fun shouldDrop(
        candidate: String,
        committedText: String,
        committedCode: String,
        remainingCode: String,
    ): Boolean {
        if (candidate.isBlank() || committedText.isBlank()) return false
        // Only a committed *pinyin* prefix may hide later repetitions. English/mixed input has
        // no committed code, so its chips always survive.
        if (committedCode.isBlank()) return false
        // No remainder means the composition is still one piece: never filter.
        if (remainingCode.isBlank()) return false
        if (!candidate.contains(committedText)) return false
        // The exact committed segment is a valid single-word candidate, not a repetition.
        if (candidate == committedText) return false
        // The remainder legitimately re-spells the committed head (e.g. houxuanshuchu).
        if (committedCode.isNotBlank() &&
            remainingCode.contains(committedCode, ignoreCase = true)
        ) {
            return false
        }
        return true
    }
}

/**
 * m03074 4: shape filter for the Chinese strip.
 *
 * The engine happily returns numbers (`9,898`, `2026`) and latin echoes while the user is
 * composing Chinese; neither belongs on the strip. A candidate counts as a pure number when it
 * contains at least one digit and nothing but digits/grouping separators, so formatted numbers
 * such as `9,898` are dropped while `2026-11-25` (a format suggestion) stays.
 */
internal object CandidateTextFilter {

    fun isPureNumber(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        var digits = 0
        for (ch in trimmed) {
            when {
                ch.isDigit() -> digits++
                ch == ',' || ch == ' ' || ch == '\u00A0' || ch == '.' -> Unit
                else -> return false
            }
        }
        return digits > 0
    }
}

/**
 * Pure candidate layering/merging.
 *
 * Rules (fixed by the strip design):
 * 1. layer order is the [Layer] declaration order;
 * 2. within one layer a higher score wins, equal scores keep the incoming order;
 * 3. duplicate text keeps the layer that comes first, then the highest score;
 * 4. emoji only ever appear at the tail.
 */
internal object CandidateLayers {

    private val layerOrder: Map<Layer, Int> = Layer.values().withIndex().associate { it.value to it.index }

    fun rank(layers: List<Ranked>): List<Ranked> = merge(layers)

    /**
     * Applies [ranker] to the Chinese engine layers then merges. A null ranker, a throwing ranker
     * or non-finite scores leave the incoming order untouched.
     */
    fun rank(
        layers: List<Ranked>,
        preedit: String,
        ranker: CandidateRanker?,
    ): List<Ranked> {
        if (ranker == null || layers.isEmpty()) return merge(layers)
        val scored = layers.map { entry ->
            if (entry.layer != Layer.SENTENCE && entry.layer != Layer.PREFIX) {
                entry
            } else {
                val score = runCatching { ranker.score(preedit, entry.text) }.getOrDefault(Double.NaN)
                if (score.isFinite()) entry.copy(score = score) else entry
            }
        }
        return merge(scored)
    }

    fun merge(layers: List<Ranked>): List<Ranked> {
        if (layers.isEmpty()) return emptyList()
        val ordered = layers
            .withIndex()
            .sortedWith(
                compareBy<IndexedValue<Ranked>> { layerOrder[it.value.layer] ?: Int.MAX_VALUE }
                    .thenByDescending { it.value.score.takeIf { score -> score.isFinite() } ?: 0.0 }
                    .thenBy { it.index }
            )
        val seen = HashSet<String>(ordered.size * 2)
        val out = ArrayList<Ranked>(ordered.size)
        for ((_, entry) in ordered) {
            if (entry.text.isBlank()) continue
            if (!seen.add(entry.text)) continue
            out.add(entry)
        }
        // Emoji are defined to sit at the tail; a stable pass keeps their relative order.
        if (out.all { it.layer != Layer.EMOJI }) return out
        val rest = out.filter { it.layer != Layer.EMOJI }
        val emoji = out.filter { it.layer == Layer.EMOJI }
        return rest + emoji
    }
}

/**
 * 26 键中英混输：从 preedit 的拉丁尾巴提取 1..3 个英文候选。
 *
 * 规则：
 * 1. 只认「拉丁尾巴」——最后一个非字母之后的连续字母；纯数字/空串没有英文候选；
 * 2. 尾巴整体是合法拼音串时不出英文（`nihao` 不会多出一个 ASCII chip）；
 * 3. 优先精确字典命中（t9-en 表），否则把尾巴原样作为「原样上屏」候选；
 * 4. 原样候选用用户输入的大小写，字典命中用表内写法，二者可同时存在（上限 3）。
 *
 * 纯函数，字典与拼音判定都由调用方注入，便于单测。
 */
internal object LatinCandidates {

    const val MAX_ENGLISH = 3
    // Distinct from learned-word indices (-104_000); a stale aux index must never change source.
    const val LATIN_INDEX_BASE = -110_000
    private const val MIN_WORD_LENGTH = 2

    fun latinIndex(slot: Int): Int = LATIN_INDEX_BASE - slot

    fun isLatinIndex(index: Int): Boolean =
        index <= LATIN_INDEX_BASE && index > LATIN_INDEX_BASE - 100

    fun extract(
        preedit: String,
        syllables: Collection<String>,
        exactHit: (String) -> String?,
    ): List<String> = candidates(preedit, syllables, exactHit).map { it.text }

    data class Candidate(val text: String, val dictionaryBacked: Boolean)

    /** The strip must show exactly this engine panel and its complete normalized rendering. */
    fun visiblePanelMatches(raw: String, panel: String, visibleRaw: String?, visibleText: String,
                            partialCommit: Boolean, lifecycleCurrent: Boolean): Boolean =
        !partialCommit && lifecycleCurrent && raw.isNotEmpty() && visibleRaw == raw && visibleText == panel

    /** Separators require the complete run in either the host or the visible engine panel. */
    fun safeComposition(raw: String, panel: String, hostComposition: String? = null,
                        panelVisible: Boolean = false): Boolean {
        if (panel.isEmpty() || !panel.all { it.isLatinLetter() }) return false
        if (raw == panel) return true
        if ((hostComposition != panel && !panelVisible) || raw.isEmpty()) return false
        var previousWasLetter = false
        val normalized = StringBuilder(raw.length)
        for (i in raw.indices) {
            val char = raw[i]
            when {
                char.isLatinLetter() -> { normalized.append(char); previousWasLetter = true }
                char == ' ' && previousWasLetter && i + 1 < raw.length && raw[i + 1].isLatinLetter() ->
                    previousWasLetter = false
                else -> return false
            }
        }
        return normalized.toString() == panel
    }

    data class Ticket(
        val session: Long,
        val generation: Long,
        val revision: Long,
        val connection: Any,
        val raw: String,
        val index: Int,
        val text: String,
        val preeditGeneration: Long = 0,
    )

    fun current(
        ticket: Ticket,
        session: Long,
        generation: Long,
        revision: Long,
        connection: Any?,
        raw: String,
        panel: String,
        visible: Boolean,
        texts: Array<String>,
        indices: IntArray,
        hostComposition: String? = null,
        panelVisible: Boolean = false,
        preeditGeneration: Long = 0,
    ): Boolean = visible && ticket.session == session && ticket.generation == generation &&
        ticket.revision == revision && ticket.connection === connection && ticket.raw == raw &&
        ticket.preeditGeneration == preeditGeneration &&
        safeComposition(raw, panel, hostComposition, panelVisible) && texts.size == indices.size &&
        texts.indices.any { indices[it] == ticket.index && texts[it] == ticket.text }

    /** Every published text represents the complete uncommitted composition. */
    fun candidates(
        preedit: String,
        syllables: Collection<String>,
        exactHit: (String) -> String?,
    ): List<Candidate> {
        val tail = latinTail(preedit) ?: return emptyList()
        EnglishNames.canonical(preedit)?.let { name ->
            return if (name == preedit) listOf(Candidate(name, true))
            else listOf(Candidate(name, true), Candidate(preedit, false))
        }
        if (tail.length < MIN_WORD_LENGTH) return emptyList()
        val lower = tail.lowercase()
        if (isPinyin(lower, syllables)) {
            // Multi-syllable splits such as ca-me-ra are ambiguous. Only a complete
            // dictionary hit can occupy a Latin slot behind the Chinese candidates.
            if (tail != preedit || lower.length < 4 || lower in syllables) return emptyList()
            val word = exactHit(lower)?.takeIf { it.equals(tail, true) } ?: return emptyList()
            return if (tail == word) listOf(Candidate(word, true))
                else listOf(Candidate(word, true), Candidate(tail, true))
        }
        val dictTail = longestSuffix(tail) { suffix -> exactHit(suffix) != null }
        val dictionary = dictTail?.let(exactHit)
        val fullDictionaryWord = tail == preedit && dictTail == tail && !dictionary.isNullOrBlank()
        val prefix = dictTail?.let { tail.dropLast(it.length) }.orEmpty()
        val safeMixedSuffix = tail == preedit && dictTail != null && dictTail.length >= 4 &&
            prefix.isNotEmpty() && isPinyin(prefix.lowercase(), syllables) && !dictionary.isNullOrBlank()
        val out = ArrayList<Candidate>(2)
        if (fullDictionaryWord) out.add(Candidate(requireNotNull(dictionary), true))
        // An exact suffix is evidence for an English offer, not permission to discard its prefix.
        // Until that prefix is decoded and displayed explicitly, the safe choice is the full run.
        if (preedit.isNotBlank() && out.none { it.text == preedit }) {
            out.add(Candidate(preedit, fullDictionaryWord || safeMixedSuffix))
        }
        return out.take(MAX_ENGLISH)
    }

    /** Stable paired reorder, shared by the strip and expanded snapshot. */
    fun promoteDictionaryBacked(
        texts: Array<String>,
        indices: IntArray,
        dictionaryBacked: Set<String>,
    ): Pair<Array<String>, IntArray> {
        if (texts.size != indices.size || texts.size < 2 || dictionaryBacked.isEmpty()) return texts to indices
        val latin = texts.indices.firstOrNull { isLatinIndex(indices[it]) && texts[it] in dictionaryBacked }
            ?: return texts to indices
        val shortInitialism = texts[latin].let { word ->
            word.length == 2 && word.all { it.lowercaseChar() in "bpmfdtnlgkhjqxrzcswy" }
        }
        val precedesLatin = if (shortInitialism) 4 else 1
        var chineseCount = 0
        var lastChinese = -1
        for (i in texts.indices) {
            if (isLatinIndex(indices[i]) || texts[i].none { it in '\u3400'..'\u9fff' }) continue
            lastChinese = i
            if (++chineseCount == precedesLatin) break
        }
        val target = if (lastChinese < 0) 0 else if (latin < lastChinese) lastChinese else lastChinese + 1
        if (latin == target) return texts to indices
        val outTexts = texts.toMutableList()
        val outIndices = indices.toMutableList()
        val text = outTexts.removeAt(latin)
        val index = outIndices.removeAt(latin)
        outTexts.add(target, text)
        outIndices.add(target, index)
        return outTexts.toTypedArray() to outIndices.toIntArray()
    }

    private fun latinTail(preedit: String): String? {
        var start = preedit.length
        while (start > 0 && preedit[start - 1].isLatinLetter()) start--
        if (start == preedit.length) return null
        return preedit.substring(start)
    }

    private fun longestSuffix(text: String, predicate: (String) -> Boolean): String? {
        for (length in text.length downTo MIN_WORD_LENGTH) {
            val suffix = text.substring(text.length - length)
            if (predicate(suffix)) return suffix
        }
        return null
    }

    /**
     * True when [text] can be fully split into known pinyin syllables (one..six letters each).
     * Used to keep 全拼输入 from growing an english "as typed" chip.
     */
    private data class SyllableCache(val source: Collection<String>, val known: Set<String>)
    @Volatile private var syllableCache: SyllableCache? = null

    fun isPinyin(text: String, syllables: Collection<String>): Boolean {
        if (text.isEmpty()) return false
        val snapshot = syllableCache
        val known = if (syllables is Set<String>) syllables
            else if (snapshot != null && syllables === snapshot.source) snapshot.known
            else syllables.toHashSet().also { syllableCache = SyllableCache(syllables, it) }
        val reachable = BooleanArray(text.length + 1)
        reachable[text.length] = true
        for (start in text.length - 1 downTo 0) {
            var end = start + 1
            val limit = minOf(text.length, start + 6)
            while (end <= limit) {
                if (reachable[end] && text.substring(start, end) in known) {
                    reachable[start] = true
                    break
                }
                end++
            }
        }
        return reachable[0]
    }

    private fun Char.isLatinLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
}
