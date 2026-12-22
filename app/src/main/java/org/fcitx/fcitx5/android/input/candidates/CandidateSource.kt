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

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateHit
import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import org.fcitx.fcitx5.android.core.candidates.CandidateQuerySource

import android.content.Context
import org.fcitx.fcitx5.android.data.contacts.ContactsCandidateIndexSnapshot
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingShape
import timber.log.Timber

/**
 * Merges several [CandidateQuerySource]s into one query entry.
 *
 * Merge rules, in order:
 *
 *  1. every source is asked exactly once; a source that throws only loses its own hits
 *     (`runCatching`, reported through [onFailure]);
 *  2. hits are stably sorted by [CandidateHit.priority], so a source's own order survives
 *     inside one priority level;
 *  3. identical text is deduplicated, keeping the highest-priority occurrence;
 *  4. the result is truncated to `limit`.
 *
 * The class is deliberately synchronous and Android-free so it can be unit tested on the JVM.
 */
internal class UnifiedCandidateSource(
    private val sources: List<CandidateQuerySource>,
    private val onFailure: (CandidateQuerySource, Throwable) -> Unit = { source, error ->
        Timber.w(error, "candidate source %s failed", source.source)
    },
) {

    /** The sources this instance was built from, in query order. */
    val sourceNames: List<String> get() = sources.map { it.source }

    /**
     * @param prefix typed prefix; empty or blank returns an empty list without asking any source
     * @param limit maximum hits after merging
     */
    fun query(prefix: String, limit: Int): List<CandidateHit> {
        if (limit <= 0) return emptyList()
        if (prefix.isEmpty()) return emptyList()
        val merged = ArrayList<CandidateHit>(limit * 2)
        for (source in sources) {
            val hits = runCatching { source.query(prefix, limit) }
                .onFailure { onFailure(source, it) }
                .getOrNull()
                ?: continue
            for (hit in hits) {
                if (hit.text.isEmpty()) continue
                merged += hit
            }
        }
        if (merged.isEmpty()) return emptyList()
        val ordered = merged.sortedBy { it.priority }
        val seen = HashSet<String>(ordered.size * 2)
        val out = ArrayList<CandidateHit>(limit)
        for (hit in ordered) {
            if (!seen.add(hit.text)) continue
            out += hit
            if (out.size >= limit) break
        }
        return out
    }

    companion object {
        /** 三.3A：统一入口的默认候选条预算。 */
        const val DEFAULT_LIMIT = 32

        // 固定优先级：LEARNING > CONTACT > CLIPBOARD > EMOJI > 表。数字越小越靠前。
        private const val RANK_LEARNING = 0
        private const val RANK_CONTACT = 1
        private const val RANK_CLIPBOARD = 2
        private const val RANK_EMOJI = 3
        private const val RANK_TABLE = 4


        // 每源预算权重，合计 12 份；避免单个源吃掉整条候选条。
        private const val SHARE_TOTAL = 12
        private const val SHARE_LEARNING = 3
        private const val SHARE_CONTACT = 2
        private const val SHARE_CLIPBOARD = 1
        private const val SHARE_EMOJI = 1
        private const val SHARE_TABLE = 5

        /**
         * 三.3A 工厂：装配“学习库 / 联系人 / 剪贴板 / 表情 / 九键表”五个真实来源。
         *
         * 固定优先级 LEARNING > CONTACT > CLIPBOARD > EMOJI > 表；每源按权重分片预算，
         * 单源异常由 [UnifiedCandidateSource] 自己的 `runCatching` 隔离。
         *
         * 只用 `context` 读系统剪贴板，不持有 Activity、不做异步初始化；真实接线由
         * HCC 侧完成（wiring-26key），本文件不碰 `HorizontalCandidateComponent`。
         */
        fun forContext(
            context: Context,
            rankerProvider: () -> UserCandidateRanker?,
            limit: Int = DEFAULT_LIMIT,
        ): UnifiedCandidateSource {
            return fromSources(
                learning = LearningCandidateSource(entries = { rankerProvider()?.entries().orEmpty() }),
                contact = ContactsCandidateSource(),
                clipboard = RecentClipboardSource(recent = { systemClipboardTexts(context) }),
                emoji = NineKeyEmojiSource(),
                table = NineKeyLocalQuerySource(
                    snapshotProvider = { NineKeyLexicon.current() },
                    digitsEncoder = { NineKeyCandidateRules.encodeDigits(it) },
                ),
                limit = limit,
            )
        }

        /**
         * 纯函数装配：工厂的真实实现，测试可以注入替身而不依赖 Android。
         * 每个源拿到 [rank]（固定优先级）与 `limit` 的分片，同文本时高优的胜出。
         */
        internal fun fromSources(
            learning: CandidateQuerySource,
            contact: CandidateQuerySource,
            clipboard: CandidateQuerySource,
            emoji: CandidateQuerySource,
            table: CandidateQuerySource,
            limit: Int = DEFAULT_LIMIT,
        ): UnifiedCandidateSource {
            val budget = maxOf(1, limit)
            return UnifiedCandidateSource(
                buildList(6) {
                    add(RankedCandidateSource(learning, share(budget, SHARE_LEARNING), RANK_LEARNING))
                    add(RankedCandidateSource(contact, share(budget, SHARE_CONTACT), RANK_CONTACT))
                    add(RankedCandidateSource(clipboard, share(budget, SHARE_CLIPBOARD), RANK_CLIPBOARD))
                    add(RankedCandidateSource(emoji, share(budget, SHARE_EMOJI), RANK_EMOJI))
                    add(RankedCandidateSource(table, share(budget, SHARE_TABLE), RANK_TABLE))
                }
            )
        }

        private fun share(limit: Int, weight: Int): Int = maxOf(1, limit * weight / SHARE_TOTAL)

        private fun systemClipboardTexts(context: Context): List<String> = runCatching {
            if (!org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().clipboard.clipboardListening.getValue()) return emptyList()
            val manager = context.getSystemService(android.content.ClipboardManager::class.java)
                ?: return emptyList()
            val clip = manager.primaryClip ?: return emptyList()
            if (clip.itemCount <= 0) return emptyList()
            val text = clip.getItemAt(0).text?.toString()
            if (text.isNullOrBlank()) emptyList() else listOf(text)
        }.getOrDefault(emptyList())
    }
}

/**
 * 三.3A：给一个源分配固定优先级与查询预算。
 *
 * 命中统一改成 [rank]：`CandidateHit.priority` 默认来自 kind，而工厂的期望顺序
 * （LEARNING > CONTACT > CLIPBOARD > EMOJI > 表）与 kind 的默认顺序（表在 learning 之前）
 * 不同。同一源内所有命中 rank 相同，合并时的稳定排序会保留该源自己的顺序。
 */
internal class RankedCandidateSource(
    private val delegate: CandidateQuerySource,
    private val budget: Int,
    private val rank: Int,
) : CandidateQuerySource {

    override val kind: CandidateKind get() = delegate.kind
    override val source: String get() = delegate.source
    override val priority: Int get() = rank

    override fun query(prefix: String, limit: Int): List<CandidateHit> {
        if (limit <= 0 || budget <= 0) return emptyList()
        return delegate.query(prefix, minOf(limit, budget)).map { it.copy(priority = rank) }
    }
}

/**
 * Nine-key dictionary source: index bucket first, then full-pinyin prefix, then the sharded
 * all-words table. Mirrors the scan used by the expanded window so that the strip and the grid
 * can never disagree about which words exist for a code.
 */
internal class NineKeyLocalQuerySource(
    private val snapshotProvider: () -> NineKeyLexicon.Snapshot?,
    private val digitsEncoder: (String) -> String?,
    private val characters: () -> NineKeyCharacters? = NineKeyCharacters::current,
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.NINEKEY_TABLE
    override val source: String = "ninekey"

    /** Legacy origin stamp; kept because the session items this source builds still carry it. */
    val origin: CandidateSession.Origin = CandidateSession.Origin.NINE_KEY_LOCAL

    override fun query(prefix: String, limit: Int): List<CandidateHit> =
        legacyQuery(prefix, null, limit).map {
            CandidateHit(it.text, kind, priority, source)
        }

    /**
     * Legacy query shape kept for `BaseExpandedCandidateWindow` and `NineKeyQueryOrderTest`:
     * the 26-key keyboard has a char code, nine-key has digits and a raw preedit.
     */
    fun query(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> =
        legacyQuery(code, preedit, limit)

    private fun legacyQuery(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> {
        if (limit <= 0) return emptyList()
        val digits = code ?: preedit?.let { runCatching { digitsEncoder(it) }.getOrNull() } ?: return emptyList()
        if (digits.length < NineKeyCandidateRules.MIN_DIGITS) return emptyList()
        val table = snapshotProvider() ?: return emptyList()
        val seen = LinkedHashSet<String>(limit * 2)
        runCatching {
            // The exact full-pinyin run is the highest-value bucket: `hebei -> 43234` has 河北 as
            // its first word, while the index bucket for the same digits is filled with long words
            // (哈尔滨分行…). `appendPrefix` deliberately skips keys of the typed length, so without
            // this call a short word that only lives in `full` can never surface.
            val exact = ArrayList<String>(32)
            table.full.appendExact(digits, exact, null, minOf(32, limit))
            NineKeyCandidateRules.confirmedInitials(table, digits)?.let(seen::add)
            seen.addAll(exact.take(5))
            val indexWords = ArrayList<String>(64)
            table.index.appendWords(digits, indexWords, 64)
            // t9-index 的键是首字母码：`274552` 既命中「长水国际机场」（csgjjc），也命中
            // 「不是很理解啊」（bshlja）。按读音形状过一遍，后者在 `bushihenlijie`
            // （2874443654543）下是 15 位，形状对不上，直接出局。
            runCatching { NineKeyReadingShape.keepExact(indexWords, digits, table.full) }
            seen.addAll(indexWords.take((5 - seen.size).coerceAtLeast(0)))
            // Keep the existing head. Exact alternatives should not be crowded
            // out by a whole page of partial matches in the expanded list.
            if (seen.size < limit) {
                seen.addAll(NineKeyClause.lookup(digits))
                val extra = ArrayList<String>(16)
                table.phrases.appendWords(digits, extra, 2)
                table.english.appendWords(digits, extra, 3)
                table.shortHotwords.appendWords(digits, extra, 3)
                table.abbrev.appendWords(digits, extra, 3)
                seen.addAll(extra)
                characters()?.entries(digits)?.take(8)?.let(seen::addAll)
            }
            seen.addAll(exact)
            seen.addAll(indexWords)
            val prefix = ArrayList<String>(256)
            table.full.appendPrefix(digits, prefix, null, 256)
            seen.addAll(prefix)
            val rest = ArrayList<String>(256)
            table.all.appendPrefix(digits, rest, 256)
            seen.addAll(rest)
        }
        return seen.take(limit).mapIndexed { index, text ->
            CandidateSession.Item(text, origin, index)
        }
    }
}

/**
 * Personal learning records as a candidate source (三.3).
 *
 * The entries are injected so this class never has to touch [UserCandidateRanker]'s storage
 * or its executor; the keyboard passes `{ ranker.entries() }`. Matching is prefix on either
 * the digit code or the word, and hits keep the ranker's own ranking by sorting on
 * `count` (descending) then `lastUsedMs` (descending).
 */
internal class LearningCandidateSource(
    private val entries: () -> List<UserCandidateRanker.Entry>,
    private val matcher: (UserCandidateRanker.Entry, String) -> Boolean = { entry, prefix ->
        entry.code.startsWith(prefix) || entry.word.startsWith(prefix)
    },
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.LEARNING
    override val source: String = "learning"

    override fun query(prefix: String, limit: Int): List<CandidateHit> {
        if (limit <= 0 || prefix.isEmpty()) return emptyList()
        val best = LinkedHashMap<String, UserCandidateRanker.Entry>()
        for (entry in runCatching { entries() }.getOrDefault(emptyList())) {
            if (entry.word.isEmpty() || !matcher(entry, prefix)) continue
            val previous = best[entry.word]
            if (previous == null || compare(entry, previous) < 0) best[entry.word] = entry
        }
        return best.values
            .sortedWith(Comparator { a, b -> compare(a, b) })
            .take(limit)
            .map { CandidateHit(it.word, kind, priority, source) }
    }

    private fun compare(a: UserCandidateRanker.Entry, b: UserCandidateRanker.Entry): Int {
        val byCount = b.count.compareTo(a.count)
        if (byCount != 0) return byCount
        return b.lastUsedMs.compareTo(a.lastUsedMs)
    }

    companion object {
        /** Build a source straight from a ranker accessor (`null` while the ranker is not ready). */
        fun fromRanker(ranker: () -> UserCandidateRanker?): LearningCandidateSource =
            LearningCandidateSource(entries = { ranker()?.entries().orEmpty() })
    }
}

/**
 * Address-book contacts (三.3 skeleton).
 *
 * The provider is injected so the keyboard can wire the real content resolver later; until then
 * the default returns nothing and the source is simply an empty page. Matching is the caller's
 * job (prefix on the raw preedit), which keeps this class free of Android APIs.
 */
internal class ContactsSource(
    private val provider: (prefix: String, limit: Int) -> List<String> = { _, _ -> emptyList() },
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.CONTACT
    override val source: String = "contact"
    val origin: CandidateSession.Origin = CandidateSession.Origin.CONTACT

    override fun query(prefix: String, limit: Int): List<CandidateHit> =
        legacyQuery(null, prefix, limit).map { CandidateHit(it.text, kind, priority, source) }

    fun query(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> =
        legacyQuery(code, preedit, limit)

    private fun legacyQuery(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> =
        prefixItems(preedit, limit, origin, provider)
}

/**
 * 三.3A：联系人候选源，读 [org.fcitx.fcitx5.android.data.contacts.ContactsCandidateInjector]
 * 已安装的只读快照，按前缀返回 [CandidateHit]（`kind = CONTACT`）。
 *
 * 它不持有 Context、不碰 ContentResolver、不申请权限：联系人读取仍然由
 * [org.fcitx.fcitx5.android.data.contacts.ContactsSuggestion] 负责，本类只做“已可见名字”
 * 的前缀过滤。未安装（索引为空）、开关关闭、权限被拒绝或前缀为空时返回空列表，绝不抛异常。
 */
internal class ContactsCandidateSource(
    private val names: () -> List<String> = { ContactsCandidateIndexSnapshot.names() },
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.CONTACT
    override val source: String = "contacts"

    override fun query(prefix: String, limit: Int): List<CandidateHit> {
        if (limit <= 0) return emptyList()
        val key = prefix.trim()
        if (key.isEmpty()) return emptyList()
        val snapshot = runCatching { names() }.getOrDefault(emptyList())
        if (snapshot.isEmpty()) return emptyList()
        val out = ArrayList<CandidateHit>(minOf(limit, snapshot.size))
        val seen = HashSet<String>(minOf(limit, snapshot.size) * 2)
        for (name in snapshot) {
            if (name.isEmpty()) continue
            // 联想层本来就不区分拉丁大小写，这里再按前缀过滤时也不区分，否则 “tom” 会漏掉 “Tom”。
            if (!name.startsWith(key, ignoreCase = true)) continue
            if (!seen.add(name)) continue
            out += CandidateHit(name, kind, priority, source)
            if (out.size >= limit) break
        }
        return out
    }
}

/**
 * Clipboard history suggestions (三.3). Injected provider keeps this class Android-free; the
 * real wiring reads `ClipboardManager.recent()` and passes the texts in.
 */
internal class ClipboardSource(
    private val provider: (prefix: String, limit: Int) -> List<String> = { _, _ -> emptyList() },
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.CLIPBOARD
    override val source: String = "clipboard"
    val origin: CandidateSession.Origin = CandidateSession.Origin.CLIPBOARD

    override fun query(prefix: String, limit: Int): List<CandidateHit> =
        legacyQuery(null, prefix, limit).map { CandidateHit(it.text, kind, priority, source) }

    fun query(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> =
        legacyQuery(code, preedit, limit)

    private fun legacyQuery(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> =
        prefixItems(preedit, limit, origin, provider)
}

/**
 * Clipboard history as a snapshot source: the keyboard hands in the already-read recent list
 * (clipboard access is Room-backed and asynchronous, so it cannot live here) and the source
 * keeps only entries containing the typed prefix.
 */
internal class RecentClipboardSource(
    private val recent: () -> List<String>,
    private val minLength: Int = 1,
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.CLIPBOARD
    override val source: String = "clipboard"

    override fun query(prefix: String, limit: Int): List<CandidateHit> {
        if (limit <= 0 || prefix.isEmpty()) return emptyList()
        val out = ArrayList<CandidateHit>(limit)
        val seen = HashSet<String>(limit * 2)
        for (text in runCatching { recent() }.getOrDefault(emptyList())) {
            if (text.length < minLength || !text.contains(prefix)) continue
            if (!seen.add(text)) continue
            out += CandidateHit(text, kind, priority, source)
            if (out.size >= limit) break
        }
        return out
    }
}

/** Emoji / kaomoji suggestions keyed by the typed code or preedit (三.3 skeleton). */
internal class EmojiSource(
    private val provider: (preedit: String, limit: Int) -> List<String> = { _, _ -> emptyList() },
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.EMOJI
    override val source: String = "emoji"
    val origin: CandidateSession.Origin = CandidateSession.Origin.EMOJI

    override fun query(prefix: String, limit: Int): List<CandidateHit> =
        legacyQuery(prefix, prefix, limit).map { CandidateHit(it.text, kind, priority, source) }

    fun query(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> =
        legacyQuery(code, preedit, limit)

    private fun legacyQuery(code: String?, preedit: String?, limit: Int): List<CandidateSession.Item> {
        if (limit <= 0) return emptyList()
        val key = code ?: preedit.orEmpty()
        if (key.isEmpty()) return emptyList()
        return provider(key, limit).asSequence()
            .filter { it.isNotEmpty() }
            .distinct()
            .take(limit)
            .mapIndexed { index, text -> CandidateSession.Item(text, origin, index) }
            .toList()
    }
}

/**
 * Thin adapter over the existing [NineKeyEmoji] table.
 *
 * The nine-key keyboard already has the emoji shorthand table loaded; this adapter only looks
 * up the two-digit code the user typed. No matching logic is duplicated here – [NineKeyEmoji.append]
 * owns the table and the ordering.
 */
internal class NineKeyEmojiSource(
    private val table: () -> NineKeyEmoji? = { NineKeyEmoji.current() },
    private val maxPerCode: Int = 2,
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.EMOJI
    override val source: String = "emoji"

    override fun query(prefix: String, limit: Int): List<CandidateHit> {
        if (limit <= 0) return emptyList()
        val code = prefix.take(2)
        if (code.length != 2 || !code.all { it in '2'..'9' }) return emptyList()
        val emoji = table() ?: return emptyList()
        val out = ArrayList<String>(maxPerCode)
        runCatching { emoji.append(code, out, minOf(maxPerCode, limit)) }
        return out.map { CandidateHit(it, kind, priority, source) }
    }
}

private fun prefixItems(
    preedit: String?,
    limit: Int,
    origin: CandidateSession.Origin,
    provider: (String, Int) -> List<String>,
): List<CandidateSession.Item> {
    if (limit <= 0) return emptyList()
    val prefix = preedit.orEmpty().trim()
    if (prefix.isEmpty()) return emptyList()
    return provider(prefix, limit).asSequence()
        .filter { it.isNotEmpty() }
        .distinct()
        .take(limit)
        .mapIndexed { index, text -> CandidateSession.Item(text, origin, index) }
        .toList()
}
