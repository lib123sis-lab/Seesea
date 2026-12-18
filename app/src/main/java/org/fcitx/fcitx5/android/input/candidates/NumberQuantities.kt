/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * G83：纯数字串 → 中文数量词（基数读法）。
 *
 * 只回答“这串数字怎么读”：`120` → 一百二十、`1005` → 一千零五、`10000` → 一万。
 * 这里不产生大写金额（壹拾贰），也不补 `元`、不加千分位——金额是另一条通道
 * （[NineKeyFormatCandidates.Actions.AMOUNT]）。
 *
 * 超过 [MAX_DIGITS] 位直接返回空：亿级以上再往上没有常用单字位名，宁可不出候选，
 * 也不截断成错误的读法。
 */
internal object NumberQuantities {

    private const val MAX_DIGITS = 9

    private val DIGIT_TEXT = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")

    /**
     * 返回最多 [max] 条读法，规范写法在前。
     *
     * - 只接受 1..9 位、不以 0 开头的纯数字；
     * - 首位是 2 且后面紧跟百/千/万/亿时，追加一条「两百/两千/两万」口语写法。
     */
    fun suggest(digits: String, max: Int = 3): List<String> {
        if (max <= 0) return emptyList()
        val raw = digits.trim()
        if (raw.length !in 1..MAX_DIGITS) return emptyList()
        if (raw.any { it !in '0'..'9' }) return emptyList()
        // 前导 0 不处理：`0` 本身和 `0123` 都不是用户想说的数量词。
        if (raw[0] == '0') return emptyList()
        val canonical = read(raw.toInt())
        if (canonical.isEmpty()) return emptyList()
        val out = ArrayList<String>(2)
        out += canonical
        if (out.size < max) {
            liangReading(canonical)?.let { if (it != canonical) out += it }
        }
        return out
    }

    /**
     * 按「亿 → 万 → 个」三段拼，每段最多四位；段与段之间缺位时补一个「零」。
     * `123456789` → 一亿 二千三百四十五万 六千七百八十九。
     */
    private fun read(value: Int): String {
        val yi = value / 100_000_000
        val wan = (value / 10_000) % 10_000
        val ge = value % 10_000
        val builder = StringBuilder()
        var needZero = false
        if (yi > 0) {
            builder.append(readSection(yi)).append('亿')
            needZero = true
        }
        if (wan > 0) {
            if (needZero && wan < 1000) builder.append('零')
            builder.append(readSection(wan)).append('万')
            needZero = true
        } else if (needZero && ge > 0) {
            // 万段整段是 0（例如 一亿零一千）：亿和个段之间必须留一个零。
            builder.append('零')
            needZero = false
        }
        if (ge > 0) {
            if (needZero && ge < 1000) builder.append('零')
            builder.append(readSection(ge))
        }
        // 10..19 口语不说「一十二」，开头的一十合并成十；一百一十、一十万零一不动中间的十。
        if (builder.startsWith("一十")) builder.deleteCharAt(0)
        return builder.toString()
    }

    /** 0 < [value] < 10000 的四位段读法，段内跳过的零只补一个。 */
    private fun readSection(value: Int): String {
        val qian = value / 1000
        val bai = (value / 100) % 10
        val shi = (value / 10) % 10
        val ge = value % 10
        val builder = StringBuilder(8)
        var started = false
        var pendingZero = false
        fun appendZeroIfNeeded() {
            if (started && pendingZero) builder.append('零')
            pendingZero = false
        }
        if (qian > 0) {
            builder.append(DIGIT_TEXT[qian]).append('千')
            started = true
        }
        if (bai > 0) {
            appendZeroIfNeeded()
            builder.append(DIGIT_TEXT[bai]).append('百')
            started = true
        } else if (started) {
            pendingZero = true
        }
        if (shi > 0) {
            appendZeroIfNeeded()
            builder.append(DIGIT_TEXT[shi]).append('十')
            started = true
        } else if (started) {
            pendingZero = true
        }
        if (ge > 0) {
            appendZeroIfNeeded()
            builder.append(DIGIT_TEXT[ge])
        }
        return builder.toString()
    }

    /** 首位 2：百/千/万/亿前可以读「两」，十（含十万）前不行（两十万是病句）。 */
    private fun liangReading(canonical: String): String? {
        if (!canonical.startsWith("二")) return null
        if (canonical.length < 2) return null
        if (canonical[1] !in "百千万亿") return null
        return "两" + canonical.substring(1)
    }
}
