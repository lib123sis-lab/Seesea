// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

/** Best paths over kana boundaries. Keep literal, exact and katakana choices in CodeTable. */
internal object JapanesePhrase {
    private val particles = "は が を の に と へ で も や から まで より では には とは ので けど ても".split(' ').toSet()
    private val endings = "です でした でしょう ですか ます ますか ました ません ませんでした ましたか ましょう しています してください しているので してから しました します して たい たいです ている てください ていた て た ない なかった ています ていました ていません たことがあります たことがありません たいと たいとおもいます たいとおもっています ていただけますか てもいいですか なければなりません なくてもいいです ください くださいませんか".split(' ').toSet()
    private val verbs = mapOf("いって" to "行って", "いった" to "行った", "きて" to "来て",
        "たべ" to "食べ", "のみ" to "飲み", "いき" to "行き", "かえり" to "帰り",
        "み" to "見", "よみ" to "読み", "かき" to "書き", "はなし" to "話し",
        "おしえ" to "教え", "つかい" to "使い", "かんがえ" to "考え",
        "おもい" to "思い", "はたらき" to "働き", "かい" to "買い")
    private val negatives = mapOf("いか" to "行か", "のま" to "飲ま", "よま" to "読ま",
        "かか" to "書か", "はなさ" to "話さ", "きか" to "聞か", "かわ" to "買わ")
    private val locations = setOf("学校","大学","会社","駅","図書館","病院","公園","空港","東京","日本")
    private val destinations = listOf("いき","いく","いか","いこう","いって","いった","かえり","かえる","つき","ついたら","むかい")
    // Resolve 行こう / 以降, 読もう etc. only with a following intention clause.
    // Leave standalone dictionary readings and literal kana untouched.
    private val volition = mapOf(
        "いこう" to "行こう", "よもう" to "読もう", "たべよう" to "食べよう",
        "のもう" to "飲もう", "かえろう" to "帰ろう", "かこう" to "書こう",
        "みよう" to "見よう", "はなそう" to "話そう", "きこう" to "聞こう",
        "かおう" to "買おう", "つかおう" to "使おう", "はたらこう" to "働こう",
        "まとう" to "待とう", "おしえよう" to "教えよう")
    private val conditionals = mapOf(
        "できたら" to "できたら", "かいたら" to "書いたら", "きいたら" to "聞いたら",
        "かったら" to "買ったら", "はなしたら" to "話したら", "きたら" to "来たら",
        "ついたら" to "着いたら", "かえったら" to "帰ったら", "いったら" to "行ったら",
        "よんだら" to "読んだら", "のんだら" to "飲んだら", "おわったら" to "終わったら",
        "たべたら" to "食べたら", "みたら" to "見たら")
    private val clauses = mapOf(
        "ために" to "ために", "ことができます" to "ことができます",
        "ことができません" to "ことができません", "つもりです" to "つもりです",
        "ことにしました" to "ことにしました", "とおもっていました" to "と思っていました",
        "とき" to "時", "まえに" to "前に", "あとで" to "後で",
        "とおもいます" to "と思います", "とおもっています" to "と思っています",
        "よていです" to "予定です", "ひつようがあります" to "必要があります")
    private val dictionaryForms = mapOf("いく" to "行く","よむ" to "読む","たべる" to "食べる",
        "のむ" to "飲む","かえる" to "帰る","かく" to "書く","みる" to "見る",
        "はなす" to "話す","きく" to "聞く","かう" to "買う","つかう" to "使う",
        "はたらく" to "働く","まつ" to "待つ","おしえる" to "教える")
    private val continuations = mapOf(
        "いって" to "行って", "よんで" to "読んで", "のんで" to "飲んで",
        "かいて" to "書いて", "はなして" to "話して", "つかって" to "使って",
        "かえって" to "帰って", "はたらいて" to "働いて", "たべて" to "食べて",
        "おしえて" to "教えて", "みて" to "見て", "ついて" to "着いて",
        "かって" to "買って", "まって" to "待って", "きいて" to "聞いて")
    private val auxiliaries = listOf("しまいました","しまいます","おきました","おきます","いませんでした","みました","ほしいです","みたいです","いただきたいです","もらえますか","から","いるので","います","いました","いません","ください","いただけますか","もいいですか")
    // Derive past and conditional forms from the て/で alternation.
    private val past = continuations.map { (kana, word) ->
        val ending = if (kana.last() == 'で') "だ" else "た"
        kana.dropLast(1) + ending to word.dropLast(1) + ending
    }.toMap()
    private val pastClauses = setOf("ことがあります", "ことがありません", "ほうがいいです", "あとで")
    private data class Path(val text: String, val cost: Int, val verb: Boolean = false)
    private val verbOnly = listOf("ます", "ませ", "まし", "たい", "なければ", "なくても", "なかった")

    fun convert(kana: String, dictionary: (String) -> List<String>): List<String> {
        if (kana.length !in 3..48 || kana.any { it !in 'ぁ'..'ゖ' && it != 'ー' }) return emptyList()
        val cells = Array(kana.length+1) { mutableListOf<Path>() }
        cells[0].add(Path("",0))
        for (i in kana.indices) {
            val beam = cells[i].sortedBy { it.cost }.distinctBy { it.text }.take(3)
            for (end in i+1..minOf(kana.length,i+12)) {
                val part = kana.substring(i,end)
                fun offer(value: String, cost: Int, verb: Boolean = false, requireVerb: Boolean = false) {
                    for (p in beam) {
                        val mismatch = if (requireVerb && !p.verb) 9 else 0
                        cells[end].add(Path(p.text + value, p.cost + cost + mismatch, verb))
                    }
                }
                if (part.length == 1) offer(part, 19)
                past[part]?.let { form ->
                    if (end == kana.length || pastClauses.any { kana.startsWith(it, end) })
                        offer(form, 3, verb = true)
                }
                if (part.endsWith('ら') && end < kana.length)
                    past[part.dropLast(1)]?.let { offer(it + "ら", 3, verb = true) }
                if (i > 0 && part in pastClauses && part !in clauses) offer(part, 1, requireVerb = true)
                if (end < kana.length) conditionals[part]?.let { offer(it, 3, verb = true) }
                if (i > 0) clauses[part]?.let { offer(it, 2) }
                volition[part]?.let { form ->
                    if (kana.startsWith("とおも", end) && clauses.keys.any { kana.startsWith(it, end) })
                        offer(form, 3, verb = true)
                }
                dictionaryForms[part]?.let { form ->
                    if (clauses.keys.any { kana.startsWith(it, end) }) offer(form, 3, verb = true)
                }
                if (i > 0 && part in particles) {
                    // Prefer a topic boundary in a clause with an object or
                    // destination. Keep isolated homophones in dictionary order.
                    val topic = part == "は" && (end + 2..minOf(end + 12, kana.lastIndex - 1)).any {
                        kana[it] in "をにへ"
                    }
                    offer(part, if (topic) -2 else 2)
                }
                if (i > 0 && part in endings) offer(part.replace("おもい", "思い"), 1,
                    requireVerb = verbOnly.any { part.startsWith(it) })
                if (part == "きのう" && kana.getOrNull(end) in listOf('は','も','の')) offer("昨日", 3)
                verbs[part]?.let { stem ->
                    if (endings.any { kana.startsWith(it,end) } || part.endsWith("て") || part.endsWith("た"))
                        offer(stem, 4, verb = true)
                }
                negatives[part]?.let { stem ->
                    if (kana.startsWith("な", end) && endings.any { kana.startsWith(it, end) })
                        offer(stem, 4, verb = true)
                }
                continuations[part]?.let { form ->
                    if (auxiliaries.any { kana.startsWith(it, end) }) offer(form, 3, verb = true)
                }
                if (i > 0 && kana[i-1] in "てで" && part in auxiliaries) offer(part, 1)
                if (part.length < 2 || part in endings || part in particles) continue
                dictionary(part).take(3).forEachIndexed { rank, word ->
                    if (word.any { it in '㐀'..'鿿' }) {
                        val motion = word in locations && kana.getOrNull(end) in listOf('に','へ') &&
                            destinations.any { kana.startsWith(it, end + 1) }
                        offer(word, (if (motion) 4 else 7) + rank * 3)
                    }
                }
            }
        }
        val ranked = cells.last().sortedBy { it.cost }.filter { it.text != kana }
        val best = ranked.firstOrNull()?.cost ?: return emptyList()
        // A single dictionary rank costs three. Do not fill the strip with paths
        // that needed an unmatched kana or an unsupported auxiliary.
        return ranked.takeWhile { it.cost <= best + 3 }.map { it.text }.distinct().take(3)
    }
}
