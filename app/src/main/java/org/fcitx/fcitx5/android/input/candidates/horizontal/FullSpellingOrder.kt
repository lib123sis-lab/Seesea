/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CandidateQuality
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion

/** Final first-page pass. Never scan the lexicon or infer a noun from individual characters. */
internal object FullSpellingOrder {
    data class FinalPage(val words: Array<String>, val ids: IntArray, val deferred: Set<String>)

    /**
     * Late stable-strip, context and correction passes may reinsert the first
     * syllable. Only promote an attested whole spelling with a live ticket.
     * A literal single syllable (先 / xian) remains a valid full reading.
     */
    fun restoreWholeHead(
        code: String, row: StripEntries, verified: List<String>, packed: List<String>,
        visibleChoice: String?, favorite: (String) -> Boolean, reading: (String) -> String?
    ) {
        val head = row.words.firstOrNull() ?: return
        if (head.length != 1 || head[0] !in '㐀'..'鿿' || row.words.size < 2 ||
            row.words.size != row.ids.size || head in verified || head in packed || favorite(head)) return
        val letters = code.replace("'", "").replace(" ", "")
        if (letters.length !in 3..40 || letters.any { it !in 'a'..'z' }) return
        // Preserve the existing context order among exact homophones, even
        // when the first exact ticket came from the full dictionary.
        val exact = when {
            verified.isEmpty() -> packed
            packed.isEmpty() -> verified
            else -> verified + packed
        }
        val result = finalReading(letters, row.words, row.ids, exact, reading) { favorite(row.words[it]) }
        if (result.first === row.words) return
        row.replace(result)
        // One pick reserves a visible slot. Two picks own the head and the
        // caller skips this default-order pass altogether.
        if (visibleChoice != null) {
            val at = row.words.indexOf(visibleChoice)
            if (at > 1) row.promote(at, 1)
        }
    }

    /** Final first-page decisions after context and native restoration. Keep every live ticket. */
    fun finish(
        preedit: String, words: Array<String>, ids: IntArray, verified: List<String>, packed: List<String>,
        protected: (String, Int) -> Boolean, reading: (String) -> String?,
    ): FinalPage {
        val exact = verified.ifEmpty { packed }
        var page = words
        var tickets = ids
        var deferred = emptySet<String>()
        if (preedit.length >= 3 && words.isNotEmpty() &&
            (words.first().length == 1 || preedit.endsWith("ma") || hasDeterminer(preedit))) {
            val code = preedit.replace("'", "").replace(" ", "")
            val result = finalReading(code, words, ids, exact, reading) { protected(words[it], ids[it]) }
            fun preserve(i: Int) = protected(result.first[i], result.second[i]) ||
                (i != 0 && result.first[i] in verified)
            val filtered = if (hasDeterminer(code))
                nounPhrase(code, result.first, result.second, { key ->
                    val known = CommonReadings.current.exactWords(key)
                    if (key == code) known + exact else known
                },
                    CandidateQuality::supported, ::preserve)
            else questionBackups(code, result.first, result.second, ::preserve)
            if (filtered.first.size < result.first.size)
                deferred = result.first.toSet() - filtered.first.toSet()
            page = filtered.first
            tickets = filtered.second
        }
        // A matched fuzzy word can be a real word, but for another spelling. In particular,
        // a nasal-final correction (xin/qu) must not bury a literal (xing/qu) on the next row.
        // Require a dictionary reading and a live ticket. A matching homophone, protected slot
        // or unknown reading keeps the engine order. Never synthesize a commit span here.
        if (page.size >= 2 && page.size == tickets.size && preedit.length in 4..40 &&
            page[0].length in 2..8 && page[0] !in verified && page[0] !in packed &&
            packed.isNotEmpty() && preedit.all { it in 'a'..'z' } &&
            page[0].all { it in '㐀'..'鿿' }) {
            fun reserved(i: Int) = tickets[i] in learnedIndices || tickets[i] <= PERSONAL_INDEX_BASE ||
                tickets[i] in (QUESTION_INDEX_BASE - 1)..QUESTION_INDEX_BASE ||
                protected(page[i], tickets[i])
            // A native prefix and the exact packed word may both be valid words.
            // Promote only an attested extension of that prefix, keeping the shorter
            // ticket available for partial commits. Never infer it from length alone.
            val head = page[0]
            val literal = (1 until page.size).firstOrNull { page[it] in packed }
            if (literal != null && (0..literal).none(::reserved)) {
                val word = page[literal]
                val extension = word.length > head.length && word.startsWith(head)
                if ((extension || word.length == 2) && word.all { it in '㐀'..'鿿' }) {
                    val other = reading(head)
                    if (!other.isNullOrBlank() && other != preedit && extension == preedit.startsWith(other)) {
                        val moved = StripPromotion.move(page, tickets, literal, 0)
                        page = moved.first
                        tickets = moved.second
                    }
                }
            }
        }
        if (page.size >= 3 && page[0].length >= 2 && (page[1].length == 1 || page[2].length == 1)) {
            val ranked = preferWordBackups(page, tickets, exact) { protected(page[it], tickets[it]) }
            page = ranked.first
            tickets = ranked.second
        }
        return FinalPage(page, tickets, deferred)
    }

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

    // Only comparison keys for this small grammar. The displayed word and its ticket stay intact,
    // including region-specific glyphs and user-selected variants.
    private val nounCharacters = "該這個種輸夾應瀏覽數據庫務戶處顯計電筆記機殼腦書屬"
        .zip("该这个种输夹应浏览数据库务户处显计电笔记机壳脑书属").toMap()

    private fun nounKey(word: String): String {
        if (word.none { it in nounCharacters }) return word
        return buildString(word.length) { word.forEach { append(nounCharacters[it] ?: it) } }
    }

    fun hasDeterminer(code: String): Boolean {
        if (code.length < 8) return false
        val compact = code.replace("'", "").replace(" ", "")
        return compact.length >= 8 && determiners.keys.any { compact.startsWith(it) }
    }

    fun nounPhrase(code: String, words: Array<String>, ids: IntArray,
                   lookup: (String) -> List<String>, supported: (String) -> Boolean,
                   protected: (Int) -> Boolean): Pair<Array<String>, IntArray> {
        val unchanged = words to ids
        if (words.size < 2 || words.size != ids.size || protected(0)) return unchanged
        val compact = code.replace("'", "").replace(" ", "")
        val start = determiners.entries.firstOrNull { compact.startsWith(it.key) } ?: return unchanged
        val prefix = start.value
        val tail = compact.substring(start.key.length)
        if (tail.isEmpty()) return unchanged
        val whole = lookup(compact).mapTo(hashSetOf(), ::nounKey)
        val noun = if (tail == "shurufa") "输入法" else {
            val attested = whole.filter { it.startsWith(prefix) }.map { it.drop(prefix.length) }
                .filter { it in deviceNouns }
            attested.ifEmpty { lookup(tail).map(::nounKey).filter { it in deviceNouns }.distinct() }
                .singleOrNull() ?: return unchanged
        }
        val phrase = prefix + noun
        val at = words.indexOfFirst { it.length == phrase.length && nounKey(it) == phrase }
        if (at < 0) return unchanged
        // A completion such as 打开文件夹 cannot consume the literal 该文件夹.
        // Keep attested homophones, native prefixes and same-length verb + noun
        // alternatives such as 改输入法. Defer unsupported whole-run guesses.
        val head = nounKey(words[0])
        if (at > 0 && (head.isEmpty() || (head.length < phrase.length && !phrase.startsWith(head)) ||
                head.any { it !in '㐀'..'鿿' } || head in whole)) return unchanged
        val keep = buildList {
            add(at)
            for (i in words.indices) {
                if (i == at) continue
                val word = words[i]
                if (word.length < phrase.length || word.any { it !in '㐀'..'鿿' } || protected(i)) {
                    add(i)
                    continue
                }
                val key = nounKey(word)
                if (key in whole || (word.length == phrase.length &&
                    (key.endsWith(noun) || supported(word) || (key != word && supported(key))))) add(i)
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
        if (code.length !in 3..40 || words.size < 2 || words.size != ids.size ||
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
        // Indexed words can be appended after all native and correction slots.
        // Only the reverse-reading fallback needs a bounded scan. Never promote
        // arbitrary generated text merely because its characters sound right.
        fun eligible(i: Int) = words[i].length in 2..code.length &&
            words[i].all { it in '㐀'..'鿿' } && !protected(i)
        val indexed = if (exact.isEmpty()) null else (1 until words.size).firstOrNull {
            words[it] in exact && eligible(it)
        }
        val index = indexed ?: (1 until minOf(words.size, 24)).firstOrNull {
            ids[it] >= 0 && code.length <= words[it].length * 6 && eligible(it) && reading(words[it]) == code
        } ?: return words to ids
        return StripPromotion.move(words, ids, index, 0)
    }

    /** Let a second exact reading or native stem occupy an otherwise single-character
     * slot. Keep the original action and avoid moving truncations of a classifier. */
    fun preferWordBackups(words: Array<String>, ids: IntArray, exact: Collection<String>,
                          protected: (Int) -> Boolean): Pair<Array<String>, IntArray> {
        if (words.size < 3 || words.size != ids.size || words[0].length < 2 ||
            words[0] !in exact) return words to ids
        var result = words to ids
        for (slot in 1..2) {
            val (page, tickets) = result
            if (page[slot].length != 1 || page[slot][0] !in '㐀'..'鿿' || protected(slot)) continue
            val head = page.first()
            val from = (slot + 1 until page.size).firstOrNull { i ->
                page[i].length >= 2 && page[i] in exact
            } ?: (slot + 1 until minOf(24, page.size)).firstOrNull { i ->
                tickets[i] >= 0 && page[i].length in 2 until head.length && head.startsWith(page[i]) &&
                    !(head.length == 4 && page[i].length == 3 &&
                        org.fcitx.fcitx5.android.input.candidates.startsWithClassifier(head))
            } ?: break
            if ((slot + 1..from).any(protected)) break
            result = StripPromotion.move(page, tickets, from, slot)
        }
        return result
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
