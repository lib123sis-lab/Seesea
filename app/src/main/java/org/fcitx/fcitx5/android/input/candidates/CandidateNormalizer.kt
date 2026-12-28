/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import java.util.Locale

/**
 * U1：候选文本归一化 + 保序去重。
 *
 * 候选条上同一个词经常以多种写法同时出现：引擎全角输出（`ＡＢＣ`）、大小写混写（`Hello`/`hello`）、
 * 繁简两套写法（`後`/`后`）、以及带零宽字符的复制粘贴结果。它们在视觉上是同一个候选，占用的却
 * 是两枚 chip 的宽度。这里给每个文本算一个「归一化 key」，只用来判等，**不改写展示文本**。
 *
 * 纯 JVM（不依赖 Android），可被单元测试直接覆盖。
 */
internal object CandidateNormalizer {

    private const val FULLWIDTH_FIRST = 0xFF01
    private const val FULLWIDTH_LAST = 0xFF5E
    private const val FULLWIDTH_OFFSET = 0xFEE0

    /** 零宽/软连字符：全角空格和 NBSP 单独当空格处理，其余不可见字符直接丢弃。 */
    private fun isInvisible(code: Int): Boolean = when (code) {
        0x00AD, // soft hyphen
        0x200B, // zero width space
        0x200C, // zero width non-joiner
        0x200D, // zero width joiner
        0x2060, // word joiner
        0x180E, // mongolian vowel separator（历史 Unicode 里的零宽字符）
        0xFEFF -> true // BOM / zero width no-break space

        else -> false
    }

    /**
     * 繁→简常用单字异体表（120 条，够覆盖日常候选；不引第三方库，也不做词组级转换）。
     *
     * 只作为判等 key 使用：即使个别字（如 `乾`→`干`）在专名里有别的读法，最坏结果也只是把两个
     * 候选当成重复项合并，不会改写用户看到的文本。
     */
    private val TRADITIONAL_TO_SIMPLIFIED: Map<Char, Char> = buildMap {
        put('們', '们'); put('這', '这'); put('個', '个'); put('說', '说'); put('時', '时')
        put('間', '间'); put('會', '会'); put('過', '过'); put('來', '来'); put('對', '对')
        put('學', '学'); put('國', '国'); put('發', '发'); put('髮', '发'); put('現', '现')
        put('點', '点'); put('麼', '么'); put('沒', '没'); put('應', '应'); put('該', '该')
        put('給', '给'); put('開', '开'); put('關', '关'); put('電', '电'); put('話', '话')
        put('車', '车'); put('東', '东'); put('見', '见'); put('覺', '觉'); put('讓', '让')
        put('為', '为'); put('與', '与'); put('專', '专'); put('業', '业'); put('體', '体')
        put('樣', '样'); put('種', '种'); put('數', '数'); put('據', '据'); put('網', '网')
        put('頁', '页'); put('產', '产'); put('實', '实'); put('際', '际'); put('記', '记')
        put('憶', '忆'); put('錯', '错'); put('誤', '误'); put('語', '语'); put('詞', '词')
        put('讀', '读'); put('寫', '写'); put('書', '书'); put('筆', '笔'); put('嗎', '吗')
        put('誰', '谁'); put('請', '请'); put('謝', '谢'); put('問', '问'); put('題', '题')
        put('錢', '钱'); put('買', '买'); put('賣', '卖'); put('貴', '贵'); put('邊', '边')
        put('進', '进'); put('遠', '远'); put('運', '运'); put('動', '动'); put('場', '场')
        put('臺', '台'); put('檯', '台'); put('颱', '台'); put('灣', '湾'); put('熱', '热')
        put('門', '门'); put('聽', '听'); put('聲', '声'); put('長', '长'); put('頭', '头')
        put('飛', '飞'); put('機', '机'); put('氣', '气'); put('圖', '图'); put('館', '馆')
        put('飯', '饭'); put('醫', '医'); put('藥', '药'); put('師', '师'); put('課', '课')
        put('試', '试'); put('驗', '验'); put('結', '结'); put('員', '员'); put('銀', '银')
        put('後', '后'); put('還', '还'); put('於', '于'); put('歲', '岁'); put('萬', '万')
        put('億', '亿'); put('週', '周'); put('準', '准'); put('乾', '干'); put('幹', '干')
        put('裡', '里'); put('裏', '里'); put('麵', '面'); put('麪', '面'); put('佈', '布')
        put('兩', '两'); put('單', '单'); put('雙', '双'); put('親', '亲'); put('愛', '爱')
        put('兒', '儿'); put('無', '无'); put('麗', '丽'); put('龍', '龙')
    }

    /**
     * 判等 key：丢弃零宽字符 → 全角转半角（含 U+3000/NBSP 转空格）→ 去首尾空白 →
     * 转小写 → 繁转简。空文本或全不可见文本返回空串。
     */
    fun key(text: String): String {
        if (text.isEmpty()) return ""
        val normalized = StringBuilder(text.length)
        for (raw in text) {
            val code = raw.code
            if (isInvisible(code)) continue
            normalized.append(
                when {
                    code == 0x3000 || code == 0x00A0 -> ' '
                    code in FULLWIDTH_FIRST..FULLWIDTH_LAST -> (code - FULLWIDTH_OFFSET).toChar()
                    else -> raw
                }
            )
        }
        val trimmed = normalized.trim().toString()
        if (trimmed.isEmpty()) return ""
        // Locale.ROOT：土耳其语环境下 'I'.lowercase() 会变成 'ı'，候选判等不能被系统语言影响。
        val lowered = trimmed.lowercase(Locale.ROOT)
        val mapped = StringBuilder(lowered.length)
        for (ch in lowered) mapped.append(TRADITIONAL_TO_SIMPLIFIED[ch] ?: ch)
        return mapped.toString()
    }

    /** 保序去重：保留第一次出现的那一项。key 相同的后续项丢弃，顺序不做任何调整。 */
    fun dedupeByKey(items: List<String>): List<String> {
        if (items.size < 2) return items
        val seen = HashSet<String>(items.size * 2)
        val out = ArrayList<String>(items.size)
        for (item in items) {
            if (seen.add(key(item))) out.add(item)
        }
        return if (out.size == items.size) items else out
    }

    /** Normalize once. Copy on the first duplicate, retaining the original native/auxiliary IDs. */
    fun dedupeIndexed(
        texts: Array<String>, ids: IntArray, committed: String? = null
    ): Pair<Array<String>, IntArray> {
        if (texts.size != ids.size || texts.isEmpty()) return texts to ids
        if (texts.size == 1) return if (texts[0] == committed) emptyArray<String>() to intArrayOf() else texts to ids
        val seen = HashSet<String>(texts.size * 2)
        var positions: IntArray? = null
        var size = 0
        for (i in texts.indices) {
            // Deduplicate before suppressing the committed word, including equivalent spellings.
            if (seen.add(key(texts[i])) && texts[i] != committed) {
                positions?.set(size, i)
                size++
            } else if (positions == null) {
                positions = IntArray(texts.size) { it }
            }
        }
        val keep = positions ?: return texts to ids
        return Array(size) { texts[keep[it]] } to IntArray(size) { ids[keep[it]] }
    }
}
