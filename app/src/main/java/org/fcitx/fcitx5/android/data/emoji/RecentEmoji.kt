/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.emoji

import android.content.Context
import org.fcitx.fcitx5.android.data.ranking.UsageDecay

/**
 * 二.7: the last few emoji picked from the strip's 😊 entry chip.
 *
 * Only the glyph string is stored (no images, no paths), newest first, capped at [MAX_RECENT].
 * A second, separate table keeps `count + lastUsedAt` per glyph so the strip can order the chip by
 * decayed usage ([UsageDecay], same 30-day half-life as text candidates) instead of pure recency.
 * The store is deliberately tiny and synchronous: the strip reads it when it binds the entry chip,
 * so it must never touch contacts/network and must never throw.
 */
internal object RecentEmoji {

    /** Newest-first cap. The product spec fixes eight entries. */
    const val MAX_RECENT = 8

    const val PREF_FILE = "emoji_recent"
    const val PREF_KEY = "emoji_recent"

    /**
     * 使用统计（次数 + 上次使用时间）单独存一份，和「最近顺序」解耦：
     * 最近列表决定「谁在榜上」，统计决定「谁排前面」。
     */
    const val PREF_USAGE_KEY = "emoji_usage"

    /** 统计最多保留多少个 emoji；最近列表只有 8 个，统计留余量以支撑衰减排序。 */
    private const val MAX_USAGE_ENTRIES = 32

    private const val USAGE_LINE = "\n"
    private const val USAGE_FIELD = "\t"

    /** U+0001 is not a valid emoji character, so it is safe as the list separator. */
    private const val SEPARATOR = "\u0001"

    fun prefs(context: Context) = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    /**
     * Storage seam: production uses [PrefsStore], JVM tests use an in-memory implementation.
     * Kept internal so the strip and the picker share one write path.
     */
    internal interface Store {
        fun read(): String?
        fun write(content: String?)

        /** 使用统计（`glyph\tcount\tlastUsedAt` 多行），与最近列表分开读写。 */
        fun readUsage(): String?
        fun writeUsage(content: String?)
    }

    internal class PrefsStore(private val prefs: android.content.SharedPreferences) : Store {
        override fun read(): String? = runCatching { prefs.getString(PREF_KEY, null) }.getOrNull()

        override fun write(content: String?) {
            runCatching {
                val editor = prefs.edit()
                if (content == null) editor.remove(PREF_KEY) else editor.putString(PREF_KEY, content)
                editor.apply()
            }
        }

        override fun readUsage(): String? =
            runCatching { prefs.getString(PREF_USAGE_KEY, null) }.getOrNull()

        override fun writeUsage(content: String?) {
            runCatching {
                val editor = prefs.edit()
                if (content == null) editor.remove(PREF_USAGE_KEY)
                else editor.putString(PREF_USAGE_KEY, content)
                editor.apply()
            }
        }
    }

    fun storeFor(context: Context): Store = PrefsStore(prefs(context))

    fun recent(context: Context): List<String> = recent(storeFor(context))

    fun recent(sink: Store): List<String> = parse(runCatching { sink.read() }.getOrNull())

    /** Records [emoji] as the newest entry and returns the new list. */
    fun record(context: Context, emoji: String): List<String> = record(storeFor(context), emoji)

    fun remove(context: Context, emoji: String) {
        val sink = storeFor(context)
        sink.write(encode(recent(sink) - emoji))
        sink.writeUsage(encodeUsage(parseUsage(sink.readUsage()) - emoji))
    }

    fun record(sink: Store, emoji: String, nowMs: Long = System.currentTimeMillis()): List<String> {
        // 注意：形参不能叫 store，否则会遮住同名的纯函数 [store]。
        val next = store(recent(sink), emoji)
        runCatching { sink.write(encode(next)) }
        val clean = emoji.trim()
        if (clean.isNotEmpty()) {
            runCatching { sink.writeUsage(encodeUsage(bump(parseUsage(sink.readUsage()), clean, nowMs))) }
        }
        return next
    }

    /** 记录并返回新的「按使用强度」顺序，供候选条一次调用完成两件事。 */
    fun recordOrdered(context: Context, emoji: String): List<String> {
        record(context, emoji)
        return usageOrdered(context)
    }

    fun clear(context: Context) = clear(storeFor(context))

    fun clear(sink: Store) {
        runCatching { sink.write(null) }
        runCatching { sink.writeUsage(null) }
    }

    /** `glyph\tcount\tlastUsedAt` —— 纯 JVM 可测的统计行。 */
    internal data class Usage(val count: Double, val lastUsedAt: Long)

    /**
     * 候选条 / 展开窗里 emoji 的展示顺序：使用强度（次数 × 30 天半衰）降序，
     * 强度相同保持「最近使用」顺序。从未统计过的老数据（只有最近列表）排在后面，不清零。
     */
    fun usageOrdered(context: Context, nowMs: Long = System.currentTimeMillis()): List<String> =
        usageOrdered(storeFor(context), nowMs)

    fun usageOrdered(sink: Store, nowMs: Long = System.currentTimeMillis()): List<String> {
        val recent = recent(sink)
        val usage = parseUsage(sink.readUsage())
        if (usage.isEmpty()) return recent
        val merged = LinkedHashSet<String>(recent.size + usage.size)
        merged.addAll(recent)
        merged.addAll(usage.keys)
        return UsageDecay.order(
            merged.toList(),
            countOf = { usage[it]?.count ?: 0.0 },
            lastUsedOf = { usage[it]?.lastUsedAt ?: 0L },
            nowMs = nowMs,
        )
    }

    /** 记一次使用：次数 +1、时间戳更新，并按衰减后的强度裁到 [MAX_USAGE_ENTRIES]。 */
    internal fun bump(previous: Map<String, Usage>, glyph: String, nowMs: Long = System.currentTimeMillis()): Map<String, Usage> {
        val old = previous[glyph]
        val next = LinkedHashMap<String, Usage>(previous.size + 1)
        next.putAll(previous)
        next[glyph] = Usage((old?.count ?: 0.0) + 1.0, nowMs)
        if (next.size <= MAX_USAGE_ENTRIES) return next
        val kept = UsageDecay.order(
            next.keys.toList(),
            countOf = { next[it]?.count ?: 0.0 },
            lastUsedOf = { next[it]?.lastUsedAt ?: 0L },
            nowMs = nowMs,
        ).take(MAX_USAGE_ENTRIES)
        val trimmed = LinkedHashMap<String, Usage>(kept.size)
        kept.forEach { trimmed[it] = next.getValue(it) }
        return trimmed
    }

    internal fun encodeUsage(usage: Map<String, Usage>): String = usage.entries.joinToString(USAGE_LINE) { (glyph, stat) ->
        "$glyph$USAGE_FIELD${stat.count}$USAGE_FIELD${stat.lastUsedAt}"
    }

    internal fun parseUsage(raw: String?): Map<String, Usage> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, Usage>()
        raw.split(USAGE_LINE).forEach { line ->
            if (line.isBlank()) return@forEach
            val first = line.indexOf(USAGE_FIELD)
            if (first <= 0) return@forEach
            val second = line.indexOf(USAGE_FIELD, first + 1)
            if (second <= first) return@forEach
            val glyph = line.substring(0, first)
            val count = line.substring(first + 1, second).toDoubleOrNull() ?: return@forEach
            val lastUsed = line.substring(second + 1).toLongOrNull() ?: return@forEach
            if (!count.isFinite() || count <= 0.0) return@forEach
            out[glyph] = Usage(count, lastUsed)
        }
        return out
    }

    /**
     * Only real emoji glyphs belong in "recent emoji": digit symbols, kaomoji and sticker items
     * picked from the same grid must not leak in. The check looks at the first code point, which
     * also covers skin-tone modifiers and ZWJ sequences (they all start with the base emoji).
     */
    fun looksLikeEmoji(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return isEmojiCodePoint(trimmed.codePointAt(0))
    }

    private fun isEmojiCodePoint(codePoint: Int): Boolean = when {
        codePoint in 0x1F000..0x1FAFF -> true // mahjong/cards, faces, transport, supplemental
        codePoint in 0x2600..0x27BF -> true   // misc symbols + dingbats (☀ ✅ ❤ ➡)
        codePoint in 0x2B00..0x2BFF -> true   // ⭐ ⬛ and friends
        codePoint in 0x2190..0x21FF -> true   // arrows (↔️ and friends)
        codePoint == 0x203C || codePoint == 0x2049 -> true // ‼ ⁉
        else -> false
    }

    /** Pure core, unit-tested on the JVM: dedupe, newest first, at most [max] entries. */
    fun store(previous: List<String>, emoji: String, max: Int = MAX_RECENT): List<String> {
        val clean = emoji.trim()
        if (clean.isEmpty()) return previous.take(max)
        return (listOf(clean) + previous)
            .filter { it.isNotBlank() }
            .distinct()
            .take(max)
    }

    internal fun encode(values: List<String>): String = values.joinToString(SEPARATOR)

    internal fun parse(raw: String?): List<String> =
        raw.orEmpty()
            .split(SEPARATOR)
            .filter { it.isNotBlank() }
            .distinct()
            .take(MAX_RECENT)
}
