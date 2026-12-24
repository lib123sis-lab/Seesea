/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion

/** Final first-page pass. Never scan the lexicon or infer a noun from individual characters. */
internal object FullSpellingOrder {
    private const val QUANTITY_TICKET = -105_400
    private val numbers = mapOf("yi" to "一", "liang" to "两", "san" to "三", "si" to "四",
        "wu" to "五", "liu" to "六", "qi" to "七", "ba" to "八", "jiu" to "九", "shi" to "十",
        "ji" to "几", "mei" to "每", "zhe" to "这", "na" to "那")
    // Ambiguous classifiers need positive evidence (一直、一致、一支 etc.).
    private val measures = mapOf("ge" to "个", "ben" to "本", "jia" to "家", "jian" to "件",
        "tiao" to "条", "zhang" to "张", "tai" to "台", "bei" to "杯", "liang" to "辆",
        "zhi" to "只", "wei" to "位", "fen" to "份")
    private val nouns = mapOf(
        "本" to "小说 教材 杂志 字典 词典 漫画 课本 图书 书籍",
        "家" to "公司 企业 酒店 饭店 商店 餐厅 医院 银行 超市 工厂",
        "件" to "事情 衣服 外套 商品 礼物 行李 裙子",
        "条" to "消息 新闻 短信 信息 道路 街道 河流 裤子 毛巾",
        "张" to "照片 图片 桌子 票据 机票 车票 名片 银行卡",
        "台" to "电脑 手机 设备 机器 电视 电视机 相机",
        "杯" to "咖啡 奶茶 牛奶 果汁 啤酒 热水 白水",
        "辆" to "汽车 轿车 卡车 自行车 电动车 公交车",
        "只" to "小猫 小狗 小鸟 兔子 老鼠 蝴蝶 熊猫 企鹅",
        "位" to "老师 朋友 同学 先生 女士 医生 客人",
        "份" to "工作 文件 资料 合同 报告 申请 简历"
    ).mapValues { it.value.split(' ').toSet() }

    // A preceding determiner can cause the engine to split 输入法 into 书 + 如法.
    // Only promote a complete candidate already offered for this exact input.
    private val determiners = mapOf("ben" to "本", "gai" to "该", "zhege" to "这个",
        "nage" to "那个", "zhekuan" to "这款", "nakuan" to "那款", "yikuan" to "一款",
        "yige" to "一个", "zhezhong" to "这种", "nazhong" to "那种")

    private val deviceNouns = setOf("输入法", "中文输入法", "文件夹", "应用程序", "浏览器", "数据库",
        "服务器", "客户端", "处理器", "显示器", "计算器", "充电器", "笔记本", "手机壳", "笔记本电脑")

    fun hasDeterminer(code: String) = code.length >= 8 && determiners.keys.any { code.startsWith(it) }

    fun nounPhrase(code: String, words: Array<String>, ids: IntArray,
                   lookup: (String) -> List<String>, supported: (String) -> Boolean,
                   protected: (Int) -> Boolean): Pair<Array<String>, IntArray> {
        val unchanged = words to ids
        if (words.size < 2 || words.size != ids.size) return unchanged
        val start = determiners.entries.firstOrNull { code.startsWith(it.key) } ?: return unchanged
        val prefix = start.value
        val tail = code.substring(start.key.length)
        val noun = if (tail == "shurufa") "输入法" else
            lookup(tail).singleOrNull { it in deviceNouns } ?: return unchanged
        val phrase = prefix + noun
        val at = words.indexOf(phrase)
        if (at < 0 || protected(0)) return unchanged
        // A completion such as 打开文件夹 cannot consume the literal 该文件夹.
        // Keep attested homophones, native prefixes and same-length verb + noun
        // alternatives such as 改输入法. Defer unsupported whole-run guesses.
        if (at > 0 && (words[0].length < phrase.length ||
                words[0].any { it !in '㐀'..'鿿' } || words[0] in lookup(code))) return unchanged
        val keep = buildList {
            add(at)
            for (i in words.indices) {
                if (i == at) continue
                val word = words[i]
                if (word.length < phrase.length || word.any { it !in '㐀'..'鿿' } ||
                    (word.length == phrase.length && word.endsWith(noun)) ||
                    protected(i) || (word.length == phrase.length && supported(word))) add(i)
            }
        }
        if (at == 0 && keep.size == words.size) return unchanged
        return Array(keep.size) { words[keep[it]] } to IntArray(keep.size) { ids[keep[it]] }
    }

    // Once an entire question is confirmed, retain its selectable prefixes.
    // Short competing assemblies belong in the expanded list, not ahead of
    // longer choices. Never manufacture a prefix with a synthetic commit span.
    fun questionBackups(code: String, words: Array<String>, ids: IntArray,
                        protected: (Int) -> Boolean): Pair<Array<String>, IntArray> {
        val unchanged = words to ids
        if (words.size < 2 || words.size != ids.size) return unchanged
        val prefix = CommonReadings.questionStart(code)?.second ?: return unchanged
        if (protected(0)) return unchanged
        val at = words.indices.firstOrNull { i ->
            val word = words[i]
            word.length >= prefix.length + 3 && word.startsWith(prefix) && word.endsWith("吗")
        } ?: return unchanged
        val head = words[at]
        // Only restore a displaced question over an equally long homophone
        // sharing the entire object. Do not override a different sentence.
        if (at > 0 && (words[0].length != head.length ||
                !words[0].regionMatches(prefix.length, head, prefix.length, head.length - prefix.length - 1)))
            return unchanged
        val keep = buildList {
            add(at)
            for (i in words.indices) {
                if (i == at) continue
                val word = words[i]
                val competing = word.length in 1..prefix.length && !head.startsWith(word)
                val wrongFrame = word.length == head.length &&
                    (!word.startsWith(prefix) || !word.endsWith("吗")) &&
                    word.regionMatches(prefix.length, head, prefix.length, head.length - prefix.length - 1)
                if (!(competing || wrongFrame) || word.any { it !in '㐀'..'鿿' } || protected(i)) add(i)
            }
        }
        if (at == 0 && keep.size == words.size) return unchanged
        return Array(keep.size) { words[keep[it]] } to IntArray(keep.size) { ids[keep[it]] }
    }

    /** Rescue an existing complete spelling even without a phrase-table hit.
     * Move its original ticket so a tap consumes the same input as before. */
    fun finalReading(code: String, words: Array<String>, ids: IntArray, exact: List<String>,
                     reading: (String) -> String?, protected: (Int) -> Boolean): Pair<Array<String>, IntArray> {
        if (code.length !in 6..40 || words.size < 2 || words.size != ids.size ||
            words[0].isEmpty() || words[0][0] !in '㐀'..'鿿' || words[0] in exact ||
            protected(0) || code.any { it !in 'a'..'z' }) return words to ids
        if (words[0].length > 1) {
            // A generated sentence may have inherited a different subject.
            // Reject that substitution only with a verified question for this exact code.
            if (!code.startsWith("ni") || !code.endsWith("ma")) return words to ids
            val expected = if (code.startsWith("nin")) '您' else '你'
            val head = words[0]
            if (head[0] == expected || head[0] !in "我他她它您你") return words to ids
            val target = expected + head.drop(1)
            val at = words.indexOf(target)
            if (at < 1 || protected(at) || (target !in exact && reading(target) != code)) return words to ids
            val keep = listOf(at) + (1 until words.size).filter { it != at }
            return Array(keep.size) { words[keep[it]] } to IntArray(keep.size) { ids[keep[it]] }
        }
        val candidates = 1 until minOf(words.size, 16)
        fun eligible(i: Int) = words[i].length in 3..code.length &&
            words[i].all { it in '㐀'..'鿿' } && !protected(i)
        val index = candidates.firstOrNull { words[it] in exact && eligible(it) }
            ?: candidates.firstOrNull { ids[it] >= 0 && eligible(it) && reading(words[it]) == code }
            ?: return words to ids
        return StripPromotion.move(words, ids, index, 0)
    }

    fun apply(code: String, words: Array<String>, ids: IntArray, exact: List<String>,
              lookup: (String) -> List<String>, hidden: (String) -> Boolean): Pair<Array<String>, IntArray> {
        val unchanged = words to ids
        if (code.length !in 4..40 || words.isEmpty() || words.size != ids.size ||
            code.any { it !in 'a'..'z' }) return unchanged
        val head = words[0]
        if (head in exact) return unchanged
        // A two-character word can occupy just four keys. Move its own ticket
        // only over its literal prefix, never over another complete reading.
        if (head.length == 1) {
            val pair = exact.singleOrNull { it.length == 2 && it.startsWith(head) }
            if (pair != null && !hidden(pair)) {
                val at = words.indexOf(pair)
                if (at > 0 && head !in lookup(code)) return StripPromotion.move(words, ids, at, 0)
            }
        }
        if (code.length < 5) return unchanged
        // A unique verified whole word beats an unattested homophone of the same length.
        val whole = exact.singleOrNull()?.takeIf { it.length >= 3 &&
            (it.length == head.length || (head.isNotEmpty() && it.startsWith(head))) }
        if (whole != null && !hidden(whole)) {
            val at = words.indexOf(whole)
            if (at > 0 && head !in lookup(code)) return StripPromotion.move(words, ids, at, 0)
        }
        if (head.length !in 4..10) return unchanged
        val number = numbers.entries.firstOrNull { code.startsWith(it.key) } ?: return unchanged
        val measure = measures.entries.filter { code.startsWith(it.key, number.key.length) }
            .maxByOrNull { it.key.length }
            ?: return unchanged
        val prefix = number.value + measure.value
        val rest = code.drop(number.key.length + measure.key.length)
        if (rest.length < 3 || head in lookup(code) || head.startsWith("哪个")) return unchanged
        val tails = lookup(rest)
        val original = head.drop(2)
        if (original !in tails) return unchanged
        // A negative predicate after a counter is weak evidence. Only replace it when
        // both the suffix dictionary and a competing whole candidate support the change.
        val alternative = if (original.startsWith('不') && measure.value == "个")
            tails.firstOrNull()?.takeIf { noun ->
                !noun.startsWith('不') && noun.length == original.length &&
                    (0 until minOf(16, words.size)).any { words[it] == prefix + noun }
            } else null
        val suffix = alternative ?: original
        if (measure.value != "个" && suffix !in nouns[measure.value].orEmpty()) return unchanged
        val phrase = prefix + suffix
        // Require a competing spelling of this prefix, not just a coincidental code boundary.
        if (head.take(2) !in lookup(code.dropLast(rest.length)) &&
            (0 until minOf(16, words.size)).none { words[it] == phrase }) return unchanged
        if (hidden(phrase)) return unchanged
        val ranked = ExactPhrasePromotion.promote(words, ids, phrase, QUANTITY_TICKET)
        // Keep another complete reading with the same counter ahead of malformed spellings.
        val other = (1 until minOf(16, ranked.first.size)).firstOrNull { i ->
            val candidate = ranked.first[i]
            candidate.startsWith(prefix) && candidate.drop(2) in tails
        }
        if (other != null) return StripPromotion.move(ranked.first, ranked.second, other, 1)
        // Native prefixes keep the rest of the spelling editable. Only displace competing
        // assemblies, including when the stability pass already restored the corrected head.
        var result = ranked
        for (length in 2 downTo 1) {
            val slot = 3 - length
            val current = result.first.getOrNull(slot) ?: break
            val part = prefix.take(length)
            if (current == part) continue
            if (current.length != phrase.length || current.drop(2) !in tails) break
            val at = result.first.indexOf(part)
            if (at <= slot || result.second[at] < 0) break
            result = StripPromotion.move(result.first, result.second, at, slot)
        }
        return result
    }
}
