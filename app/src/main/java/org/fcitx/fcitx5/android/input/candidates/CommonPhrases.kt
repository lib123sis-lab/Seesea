package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import org.fcitx.fcitx5.android.data.ranking.CommonPhrases as RankingCommonPhrases

/**
 * m02501 A: colloquial phrase read side for the 26-key path.
 *
 * The table is the `ranking/common-phrases.tsv` asset (`pinyin<TAB>word`) maintained together with
 * the candidate aligner; reading it through [RankingCommonPhrases] keeps a single parse and a single
 * normalisation rule for both consumers. [BUILTIN] is only used when the packaged asset is missing or
 * empty, so the acceptance phrase (`xingba -> 行吧`) still works on an older asset.
 */
internal object CommonPhrases {

    const val ASSET_PATH = "ranking/common-phrases.tsv"
    const val MAX_RESULTS = 3

    /** Minimal fallback table used only when the asset is unavailable. */
    private val BUILTIN: Map<String, List<String>> = linkedMapOf(
        "xingba" to listOf("行吧"),
        "haoba" to listOf("好吧"),
        "shiba" to listOf("是吧"),
        "duiba" to listOf("对吧"),
        "xingbuxing" to listOf("行不行"),
        "meimaobing" to listOf("没毛病"),
        "juele" to listOf("绝了"),
        "zhenxiang" to listOf("真香"),
        "shuode" to listOf("说得"),
        "zhide" to listOf("值得"),
        "wuyu" to listOf("无语"),
        "wunai" to listOf("无奈"),
        "jiayou" to listOf("加油"),
        "meishi" to listOf("没事"),
        "youshi" to listOf("有事"),
        "mashang" to listOf("马上"),
        "dengyixia" to listOf("等一下"),
        "zhidaole" to listOf("知道了"),
        "mingbai" to listOf("明白"),
        "haode" to listOf("好的"),
        "duide" to listOf("对的"),
        "taihaole" to listOf("太好了"),
        "zhende" to listOf("真的"),
        "zenmele" to listOf("怎么了"),
        "weishenme" to listOf("为什么"),
        "shenme" to listOf("什么"),
        "keyi" to listOf("可以"),
        "bukeyi" to listOf("不可以"),
        "xiexie" to listOf("谢谢"),
        "bukeqi" to listOf("不客气"),
    )

    /** Builtin table for the no-asset fallback and for tests; null = delegate to the ranking table. */
    @Volatile
    private var table: Map<String, List<String>>? = null

    fun isLoaded(): Boolean = table != null || RankingCommonPhrases.pinyinCount > 0

    /**
     * Loads once. The ranking table parses the shipped asset; if the asset is absent/empty the
     * builtin table takes over so the strip never loses the acceptance phrases.
     */
    fun load(context: Context) {
        if (isLoaded()) return
        synchronized(this) {
            if (isLoaded()) return
            runCatching {
                RankingCommonPhrases.load { name -> context.assets.open(name) }
            }
            if (RankingCommonPhrases.pinyinCount == 0) table = BUILTIN
        }
    }

    fun install(entries: Map<String, List<String>>) {
        table = entries.mapValues { (_, words) -> words.filter { it.isNotBlank() }.distinct() }
            .filterValues { it.isNotEmpty() }
    }

    /** Exact pinyin lookup, at most [max] phrases, in table order. */
    fun lookup(pinyin: String, max: Int = MAX_RESULTS): List<String> {
        val key = pinyin.trim().lowercase().replace(" ", "").replace("'", "")
        if (key.isEmpty()) return emptyList()
        val own = table
        if (own != null) return own[key]?.take(max.coerceAtLeast(1)).orEmpty()
        return RankingCommonPhrases.lookup(pinyin).take(max.coerceAtLeast(1))
    }

    fun clear() {
        table = null
    }

    internal fun parse(lines: Sequence<String>): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val fields = trimmed.split('\t')
            if (fields.size < 2) continue
            val key = fields[0].trim().lowercase().replace(" ", "").replace("'", "")
            val word = fields[1].trim()
            if (key.isEmpty() || word.isEmpty() || key.any { it !in 'a'..'z' }) continue
            val bucket = out.getOrPut(key) { ArrayList(2) }
            if (bucket.size < MAX_RESULTS && word !in bucket) bucket.add(word)
        }
        return out
    }
}
