/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.core.content.edit
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.lm.EnglishBigram
import timber.log.Timber

/**
 * 26 键编辑距离 1 纠错（漏键/多键/相邻换位）。
 *
 * Only missing/extra/transposed characters are generated; substitutions are already covered by
 * the neighbor generator. Callers interleave the two fallback streams.
 */
internal object EditDistanceCorrection {

    const val MAX_VARIANTS = 128
    const val MAX_RESULTS = 8
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz"

    fun isEligible(preedit: String): Boolean =
        preedit.length >= 3 && preedit.all { it in 'a'..'z' || it in 'A'..'Z' }

    /** At most [max] unique distance-1 variants: delete, insert, swap adjacent. */
    fun variants(preedit: String, max: Int = MAX_VARIANTS): List<String> {
        if (!isEligible(preedit) || max <= 0) return emptyList()
        val source = preedit.lowercase()
        val out = LinkedHashSet<String>(max * 3)
        fun add(candidate: String) {
            if (out.size < max && candidate != source) out.add(candidate)
        }
        // Include every position before moving to the next insertion letter.
        val slots = minOf(source.length + 1, maxOf(2, max / 3))
        for (slot in 0 until slots) {
            val i = slot * source.length / (slots - 1)
            if (i < source.length) add(source.removeRange(i, i + 1))
            if (i < source.lastIndex && source[i] != source[i+1])
                add(source.take(i) + source[i+1] + source[i] + source.drop(i+2))
        }
        for (c in "hngaeiouv" + ALPHABET) for (i in 0..source.length) {
            if (out.size >= max) return out.toList()
            add(source.take(i) + c + source.drop(i))
        }
        return out.toList()
    }
}

/**
 * 本地 emoji 推荐：30 组常用语义，不联网、不读用户文本。
 *
 * The table is intentionally tiny and conservative; only the first candidate is considered, so
 * the strip gains one optional chip and never reorders the engine page.
 */
internal object EmojiSuggestions {

    /**
     * Full-pinyin triggers. Initial shortcuts are explicit, never inferred from
     * an ambiguous first character (e.g. m must not guess 吗 and offer 🤔).
     */
    private val pinyinGroups: Map<String, String> = mapOf(
        "xiao" to "😄", "haha" to "😄", "kaixin" to "😄", "gaoxing" to "😄",
        "ai" to "❤️", "xihuan" to "❤️", "aini" to "❤️",
        "zan" to "👍", "dianzan" to "👍", "lihai" to "👍", "bang" to "👍",
        "ku" to "😢", "nanguo" to "😢", "shangxin" to "😢",
        "xiexie" to "🙏", "ganxie" to "🙏",
        "jiayou" to "💪", "nuli" to "💪",
        "hao" to "👌", "keyi" to "👌", "xing" to "👌",
        "wanan" to "🌙", "shuijiao" to "🌙",
        "zao" to "☀️", "zaoan" to "☀️", "zaoshang" to "☀️",
        "shengri" to "🎂", "kuaile" to "🎂",
        "gongxi" to "🎉", "qingzhu" to "🎉",
        "huo" to "🔥", "remen" to "🔥", "liuxing" to "🔥",
        "qian" to "💰", "hongbao" to "💰", "facai" to "💰",
        "chi" to "🍜", "fan" to "🍜", "meishi" to "🍜",
        "he" to "☕", "kafei" to "☕", "cha" to "☕",
        "xiayu" to "🌧️", "yu" to "🌧️",
        "taiyang" to "🌞", "qing" to "🌞",
        "hua" to "🌹", "meigui" to "🌹",
        "mao" to "🐱", "miao" to "🐱",
        "gou" to "🐶", "wang" to "🐶",
        "xin" to "💗", "xindong" to "💗",
        "nani" to "😲", "shenme" to "😲", "shenmegui" to "😳", "zhenjia" to "😮",
        "buhuiba" to "😯", "jingdai" to "😲", "zhenjing" to "😲",
        "wuyu" to "😑", "wunai" to "😮‍💨", "ganga" to "😅", "lianhong" to "😳",
        "haipa" to "😨", "weiqu" to "🥺", "yihuo" to "🤔", "haoqi" to "🤔",
        "jing" to "😮", "jingya" to "😮", "tianna" to "😮",
        "nu" to "😠", "shengqi" to "😠",
        "lei" to "😪", "kun" to "😪",
        "shuai" to "😎",
        "yiwen" to "🤔", "weishenme" to "🤔", "ma" to "🤔", "sikao" to "🤔",
        "shengli" to "✌️",
        "feiji" to "✈️", "lvxing" to "✈️",
        "yinyue" to "🎵", "ge" to "🎵",
        "shu" to "📚", "xuexi" to "📚",
    )

    /**
     * @param preedit full pinyin composition (spaces are ignored)
     * @param nineKeyDigits exact nine-key digit run, or null for 26-key
     */
    /**
     * 两字母表情缩写：26 键上直接敲 `xs`/`xk`/`sk` 也要出对应表情。
     *
     * 九键走数字码（97/95/75）由 NineKeyEmoji 的白名单处理；26 键没有数字码，
     * 只靠 [pinyinGroups] 的话这两个缩写永远命中不了（那里只有完整拼音键），
     * 于是笑类表情在 26 键上根本不出现——这正是用户报的「白名单没生效」。
     */
    private val shortEmoji: Map<String, String> = mapOf(
        "xs" to "\uD83E\uDD23",  // 🤣
        "xk" to "\uD83D\uDE02",  // 😂
        "sk" to "\uD83E\uDD14"   // 🤔
    )

    fun forInput(preedit: String?, nineKeyDigits: String?): String? {
        if (nineKeyDigits == NINE_KEY_THINKING) return "\uD83E\uDD14"
        if (nineKeyDigits == null && preedit.equals("h", ignoreCase = true)) return pinyinGroups["hao"]
        val key = preedit.orEmpty().lowercase().filter { it in 'a'..'z' }
        shortEmoji[key]?.let { return it }
        return pinyinGroups[key]
    }

    private const val NINE_KEY_THINKING = "75"
}

/**
 * `t9-en.txt` prefix suggestions for English mode. The asset holds 20,000 words; it is parsed
 * once on an IO thread and queried by prefix, so no engine call and no network is involved.
 * The whole asset is loaded on purpose: truncating it to the first few thousand lines used to
 * hide common words such as `most`.
 */
internal object T9EnglishSuggestions {

    private const val ASSET = "usr/share/fcitx5/pinyin/t9-en.txt"
    private const val MAX_WORDS = 40_000

    @Volatile
    private var loaded: Array<Pair<String, String>>? = null

    /** Lowercase form of every loaded word, for O(1) exact-hit probes from `LatinCandidates`. */
    @Volatile
    private var wordIndex: Set<String>? = null

    /**
     * Same pairs as [loaded], bucketed by the first two digits of their code. A prefix query
     * only has to walk its own bucket, which keeps [suggest] off the hot path for a 19k table
     * while preserving the original file order inside each bucket.
     */
    @Volatile
    private var buckets: Map<String, Array<Pair<String, String>>>? = null

    @Volatile
    private var loading = false

    fun isLoaded(): Boolean = loaded != null

    /** Canonical lowercase table word for [word], or null when the asset has no such word. */
    fun lookup(word: String): String? {
        val index = wordIndex ?: return null
        val key = word.lowercase()
        return if (key in index) key else null
    }

    fun load(context: Context) {
        if (loaded != null || loading) return
        synchronized(this) {
            if (loaded != null || loading) return
            loading = true
        }
        runCatching {
            context.assets.open(ASSET).bufferedReader().useLines { lines ->
                val out = ArrayList<Pair<String, String>>(256)
                for (raw in lines) {
                    if (out.size >= MAX_WORDS) break
                    val word = raw.trim().substringBefore('|').trim()
                    if (word.isEmpty() || !word.all { it in 'a'..'z' || it in 'A'..'Z' }) continue
                    out.add(word to digits(word))
                }
                wordIndex = out.mapTo(HashSet(out.size)) { it.first.lowercase() }
                buckets = out.groupBy { it.second.take(2) }.mapValues { (_, rows) -> rows.toTypedArray() }
                loaded = out.toTypedArray()
            }
        }.onFailure { Timber.w(it, "t9-en asset load failed") }
        loading = false
    }

    fun suggest(preedit: String, max: Int): List<String> {
        val table = loaded ?: return emptyList()
        if (max <= 0 || preedit.isEmpty()) return emptyList()
        val query = digits(preedit)
        if (query.isEmpty()) return emptyList()
        val source = if (query.length >= 2) buckets?.get(query.take(2)) ?: return emptyList() else table
        val out = ArrayList<String>(max)
        for ((word, code) in source) {
            if (code.startsWith(query) && word !in out) out.add(word)
            if (out.size >= max) break
        }
        return EnglishBigram.rank(previousEnglishWord(preedit), out)
    }

    /** The last complete English word typed before the in-progress token, if any. */
    private fun previousEnglishWord(preedit: String): String? {
        var end = preedit.length
        while (end > 0 && (preedit[end - 1].isLetter() || preedit[end - 1] == '\'')) end--
        var index = end - 1
        while (index >= 0 && !preedit[index].isLetter()) index--
        if (index < 0) return null
        var start = index
        while (start >= 0 && (preedit[start].isLetter() || preedit[start] == '\'')) start--
        val word = preedit.substring(start + 1, index + 1).lowercase()
        return word.ifBlank { null }
    }

    private fun digits(text: String): String = buildString {
        for (raw in text) {
            when (raw.lowercaseChar()) {
                in 'a'..'c' -> append('2')
                in 'd'..'f' -> append('3')
                in 'g'..'i' -> append('4')
                in 'j'..'l' -> append('5')
                in 'm'..'o' -> append('6')
                in 'p'..'s' -> append('7')
                in 't'..'v' -> append('8')
                in 'w'..'z' -> append('9')
            }
        }
    }
}

/** 去重显示合并：相同文本只留第一条，权重/来源天然取最先出现（最高优先级）的一条。 */
internal object CandidateDedupe {

    fun dedupe(
        texts: Array<String>,
        nativeIndices: IntArray,
    ): Pair<Array<String>, IntArray> {
        require(texts.size == nativeIndices.size) { "texts/indices mismatch" }
        val seen = HashSet<String>(texts.size)
        val outTexts = ArrayList<String>(texts.size)
        val outIndices = ArrayList<Int>(texts.size)
        for (i in texts.indices) {
            val text = texts[i]
            if (text.isEmpty() || !seen.add(text)) continue
            outTexts.add(text)
            outIndices.add(nativeIndices[i])
        }
        return outTexts.toTypedArray() to outIndices.toIntArray()
    }
}

/**
 * 轻量来源分层：引擎没有把 exact/prefix/abbrev 元数据透传到候选栏，所以这里只区分可证明的
 * 视觉组（键盘本地 / 引擎其他 / 单字 / 英文 / 表情）。分隔点最多两个，避免噪音。
 */
internal object CandidateGroups {

    const val LOCAL = 0
    const val ENGINE = 1
    const val SINGLE = 2
    const val ENGLISH = 3
    const val EMOJI = 4

    fun groupOf(text: String, nativeIndex: Int): Int = when {
        nativeIndex < 0 -> LOCAL
        isEmoji(text) -> EMOJI
        text.codePointCount(0, text.length) == 1 -> SINGLE
        isAscii(text) -> ENGLISH
        else -> ENGINE
    }

    fun separators(groups: IntArray, maxSeparators: Int = 2): Set<Int> {
        if (groups.size < 2) return emptySet()
        val out = LinkedHashSet<Int>()
        for (i in 1 until groups.size) {
            if (groups[i] != groups[i - 1]) {
                out.add(i)
                if (out.size >= maxSeparators) break
            }
        }
        return out
    }

    private fun isAscii(text: String): Boolean = text.all { it.code < 128 && !it.isWhitespace() }

    private fun isEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        val codePoint = text.codePointAt(0)
        return codePoint in 0x1F000..0x1FAFF || codePoint in 0x2600..0x27BF
    }
}

/**
 * 来源分层分隔：只在组边界画 1px 竖线，最多两个。Flexbox 水平排列，分隔线贴在 chip 左侧，
 * 用主题 divider 颜色，不引入额外 padding（避免候选条宽度跳变）。
 */
internal class CandidateGroupDecoration(private val divider: Drawable, private val compact: () -> Boolean = { false }) : RecyclerView.ItemDecoration() {

    private var separators: Set<Int> = emptySet()

    fun update(groups: IntArray) {
        separators = CandidateGroups.separators(groups)
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        if (compact() || separators.isEmpty() || parent.childCount == 0) return
        val height = parent.height
        for (position in separators) {
            val child = parent.getChildAt(position) ?: continue
            if (child.top >= height) continue
            val left = child.left - maxOf(1, divider.intrinsicWidth)
            divider.setBounds(left, child.top, left + maxOf(1, divider.intrinsicWidth), child.bottom)
            divider.draw(c)
        }
    }
}
