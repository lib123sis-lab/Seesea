/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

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
