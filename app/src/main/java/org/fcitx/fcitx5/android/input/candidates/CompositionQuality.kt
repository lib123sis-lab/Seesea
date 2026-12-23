// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** One immutable decision for the strip and subsequent native pages of the same composition.
 * A dictionary miss alone is never a reason to hide a free sentence. */
internal class CompositionQuality(
    private val head: String,
    private val initials: Boolean,
    private val verified: Collection<String>,
    private val known: (String) -> Boolean,
    private val joined: (String) -> Boolean = CandidateQuality::supported,
) {
    private val quantity = startsWithClassifier(head)

    // Only competing partial readings. Preserve literal prefixes and common possessives.
    private fun brokenPrefix(word: String): Boolean {
        if (word.length !in 2..3 || head.length < 4 || word[0] !in "我你他她您" ||
            word[0] != head[0] || head.startsWith(word) || word in verified) return false
        val tail = word.substring(1)
        if (initials && tail.length == 2 && tail[0] in "并还却也又都既" && tail[1] in "不没未") return true
        // Only challenge a noun competing with a modal/negative or a verb. Avoid
        // generalizing this to possessives such as 我电脑 or 你学校.
        val table = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
        if (head[1] !in "想要会能不没还应该打去在" && table.posOf(head.substring(1, 3)) != "t")
            return false
        if (known(word) || tail in possessives) return false
        if (table.has(word) || table.posOf(tail) != "n") return false
        return !subjectPair(word.take(1), tail)
    }

    private companion object {
        val functionWords = setOf("家", "是", "有", "想", "看", "去", "来", "能", "要", "会", "在", "给", "好", "说", "记", "做", "帮", "吃", "用", "懂")
        val dangling = setOf("既", "即", "及", "极", "与", "却", "虽", "而", "但", "向", "并")
        val possessives = "爸 妈 爹 娘 哥 姐 弟 妹 爷 奶 儿 女 家 爸爸 妈妈 父母 家人 儿子 女儿 孩子 老婆 老公 朋友 同学 同事 老师 老板 学校 公司 手机 名字 身体 车 书 钱 手 腿 头 心 眼 脸".split(' ').toSet()
    }

    // After a segmented selection only the remaining text is available. Do not
    // re-rank its complete alternatives or invalidate a ticket from the engine.
    // Check completions against the actual final syllable. Only compare a full
    // spelling when its winning character confirms the split. Never load an index here.
    fun weakCompletion(word: String, endings: Collection<String>): Boolean {
        if (head.length !in 3..16 || word.length != head.length || word == head ||
            endings.isEmpty() || word in verified || word.last().toString() in endings ||
            word.any { it !in '㐀'..'鿿' } || known(word)) return false
        val pos = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
        if (pos.has(word)) return false
        val tail = word.takeLast(2)
        val incomplete = word.last() in "个把被的了和与或但而在向" &&
            word.regionMatches(0, head, 0, head.length - 1)
        return (incomplete || (!known(tail) && !pos.has(tail))) && !joined(word)
    }

    fun weakSegment(word: String): Boolean {
        if (head.length != 3 || word.length != 2 || word in verified ||
            head[0] !in "去来回到" || known(word) || word.any { it !in '㐀'..'鿿' }) return cutsPair(word)
        val pos = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
        val tail = head.substring(1)
        return known(tail) && pos.has(tail) && !pos.has(word) &&
            !subjectPair(word.take(1), word.takeLast(1))
    }

    fun cutsPair(word: String): Boolean {
        if (head.length !in 3..16 || word.length != head.length - 1 ||
            !head.startsWith(word) || word in verified || known(word)) return false
        val pos = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
        if (pos.has(word)) return false
        if (word.length > 2) {
            val ending = word.takeLast(2)
            if (known(ending) || pos.has(ending)) return false
        }
        val pair = head.takeLast(2)
        return known(pair) && pos.has(pair)
    }

    // A modal followed by a verb has stronger support than an unattested noun
    // substitution. Defer rather than delete: a place, name or colloquial use can be intended.
    internal fun weakPredicate(word: String, tag: (String) -> String?): Boolean {
        if (initials || head.length !in 4..20 || word.length != head.length ||
            word == head || word in verified || !word.regionMatches(0, head, 0, head.length - 2) ||
            known(word)) return false
        val frame = head.dropLast(2)
        if (frame.last() !in "想要会能去来得该" &&
            !frame.endsWith("正在") && !frame.endsWith("准备") &&
            !frame.endsWith("打算") && !frame.endsWith("继续")) return false
        val target = head.takeLast(2)
        val alternative = word.takeLast(2)
        if (tag(target) != "v" || tag(alternative) != "n" || known(word.takeLast(3))) return false
        return !joined(word) && !subjectPair(word.dropLast(2).takeLast(1), alternative)
    }

    // A productive negative predicate may also form a valid verb complement.
    // Keep both, but prefer the anchored personal reading and attested alternatives.
    internal fun speculativeInitial(word: String): Boolean {
        if (!initials || head.length !in 4..8 || word.length != head.length ||
            head[0] !in "我你他她您" || head[1] !in "不没" ||
            word == head || !word.regionMatches(2, head, 2, head.length - 2) ||
            word in verified || word.any { it !in '㐀'..'鿿' }) return false
        // Changing the subject to a verb can form a natural complement (玩不明白).
        if (word[0] != head[0] || word[1] !in "便并被把必别本") return false
        if (!known(head) && !known(head.substring(2))) return false
        return !known(word) && !org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.has(word) &&
            !joined(word)
    }

    // A valid suffix alone (e.g. 粗暴) cannot establish a competing three-character
    // word. Require independent support before filling the strip with a different split.
    internal fun weakShortAlternative(word: String, indexed: (String) -> Boolean): Boolean {
        if (word == head || word.length != head.length || word.length !in 3..4 || word in verified)
            return false
        if (initials) {
            return incompleteInitial(word) &&
                !indexed(word) && !joined(word)
        }
        if (word.last() == head.last() || word[1] == head[1]) return false
        val compete = when (word.length) {
            3 -> head in verified && indexed(head.take(2)) && !indexed(word.take(2))
            else -> head[0] != word[0] && head[0] == head[2] && word[0] == word[2] &&
                indexed(head.take(2)) && indexed(head.takeLast(2)) &&
                !indexed(word.take(2)) && !indexed(word.takeLast(2))
        }
        return compete && !indexed(word) && !joined(word)
    }

    // Prefer verified predicate phrases to unsupported 2+2 homophone splices.
    // Preserve attested alternatives, near-identical technical terms and names.
    internal fun weakSplice(word: String): Boolean {
        if (initials || head.length != 4 || head !in verified || word.length != 4 ||
            word in verified || word.any { it !in '㐀'..'鿿' }) return false
        val classical = head.endsWith("之何") || head.endsWith("奈何")
        if (classical) {
            if (word[1] == head[1] || word[3] == head[3]) return false
        } else if (head[1] !in "觉感有到得" || word[0] == head[0] || word[1] == head[1]) return false
        if (known(word)) return false
        val pos = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
        if (pos.has(word) || joined(word)) return false
        val left = word.take(2)
        val right = word.takeLast(2)
        if (classical) return !known(right) && !pos.has(right)
        return pos.posOf(left) == "a" || (!known(right) && !pos.has(right) && !known(left))
    }

    // Keep a coherent verb + interrogative after a time expression or a
    // personal modal. A dictionary entry for each half alone is weak evidence.
    internal fun weakQuestionBackup(word: String, tag: (String) -> String?): Boolean {
        if (initials || head.length !in 4..10 || head.last() !in "啥哪谁" ||
            word.length != head.length || word == head || word in verified) return false
        val split = head.length - 2
        val modal = split == 2 && head[0] in "我你他她您" && head[1] in "想要能会"
        if (!modal && tag(head.substring(split - 2, split)) != "t") return false
        if (tag(head[split].toString())?.startsWith("v") != true) return false
        val weak = if (word.regionMatches(0, head, 0, split)) {
            word.last() !in "啥哪谁吗呢吧呀啊了" && word[split] != head[split]
        } else {
            // The decoder may replace both halves at once. Do not promote a
            // second unrelated splice when the first one is moved back.
            modal && (word[0] !in "我你他她您" || word[1] !in "想要能会")
        }
        return weak && !known(word) && tag(word) == null && !joined(word)
    }

    fun defer(word: String): Boolean {
        if (word.length !in 2..16 || word in verified ||
            word.any { it !in '㐀'..'鿿' }) return false
        val pos = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
        // Demote only the competing classifier in an otherwise identical
        // phrase. Preserve real words, personal readings and attested joins.
        if (quantity && word.length == head.length && word.first() == head.first() &&
            word.regionMatches(2, head, 2, head.length - 2) && word[1] != head[1] &&
            when (head[1]) {
                '张' -> word[1] in "章彰涨帐"
                '件' -> word[1] in "建渐践"
                '杯' -> word[1] in "悲卑背"
                '辆' -> word[1] in "亮谅晾"
                '条' -> word[1] in "跳调挑"
                '份' -> word[1] in "奋愤粪"
                else -> false
            } && !known(word) && !pos.has(word) && !joined(word)) return true
        if (weakShortAlternative(word) { known(it) || pos.has(it) }) return true
        if (speculativeInitial(word) || weakSplice(word) || weakPredicate(word, pos::posOf) ||
            weakQuestionBackup(word, pos::posOf)) return true
        // With a dictionary-backed repeated reading, reserve the leading places for
        // real pairs. E.g. 仅仅 / 紧紧 before an accidental 金近. Keep all tickets.
        if (!initials && word.length == 2 && head.length == 2 && head in verified &&
            head[0] == head[1] && word[0] != word[1] && !known(word) && !pos.has(word) &&
            !subjectPair(word.take(1), word.takeLast(1))) return true
        // A subjectless double negative is grammatical in context, but weak
        // as an isolated abbreviation competing with a known personal phrase.
        if (initials && word.length == head.length && head.startsWith("我不") &&
            word.startsWith("无不") && word.regionMatches(2, head, 2, head.length - 2) &&
            known(head) && !known(word) && !pos.has(word) && !joined(word)) return true
        if (head.startsWith(word)) {
            val end = word.length
            if (head.length < 5) return cutsPair(word)
            if (end !in 2 until head.length || known(word) || pos.has(word)) return false
            // Prefer a complete boundary over a prefix ending mid-word (去上 | 班).
            val across = head.substring(end - 1, end + 1)
            if (end == 2) return word[0] in "我你他她您" &&
                pos.posOf(across) == "t"
            val left = word.takeLast(2)
            return (known(across) || pos.has(across)) && !known(left) && !pos.has(left)
        }
        // A name with one initial per character may be the intended game term.
        // Penalise only speculative completions that require extra syllables.
        if (initials && word.length > head.length && !pos.has(word) &&
            word.any { org.fcitx.fcitx5.android.data.ranking.isRare(it.toString()) }) return true
        if (word.length >= head.length || word[0] !in "我你他她它您" || pos.has(word)) return false
        val plural = word.length == 3 && word[1] == '们'
        if (!plural && word.length != 2) return false
        val tail = word.takeLast(1)
        if (tail in possessives || tail in functionWords) return false
        val tag = pos.posOf(tail)
        // Classifiers and numerals need another syllable. A noun in place of
        // a time expression may itself be a valid entry (e.g. 我命 / 我明天).
        val competing = !plural && head.length >= 4 && head[0] == word[0] &&
            head[1] in "想要能会" && !known(word) && known(head.take(2)) && known(head.take(3))
        val weak = competing || tag == "q" || tag == "m" || tag == "tg" || tag == "zg" ||
            tag == "n" || tail in dangling
        return weak && !subjectPair(word.dropLast(1), tail)
    }

    fun reject(word: String): Boolean {
        if (brokenPrefix(word)) return true
        if (word.length == 2 && head in verified && !head.startsWith(word) &&
            word[0] in "我你他她它您" && word[1] in "既及虽却而但" && word !in verified) return true
        if (word.length !in 3..32 || word.any { it !in '㐀'..'鿿' } ||
            head.startsWith(word) || word in verified || known(word)) return false
        val n = word.length
        if (quantity && n == head.length && word[1] == '各' && word.regionMatches(2, head, 2, n - 2))
            return true
        return suspicious(word, n) && !joined(word)
    }

    private fun suspicious(word: String, n: Int): Boolean {
        if (n >= 4 && n < head.length && word.last() in "被把与及既虽却而但或" &&
            !known(word.takeLast(2))) return true
        // A verb that follows 想/要 cannot normally be the object of 向/对.
        // Keep nominal objects, ambiguous tags, and dictionary phrases.
        if (n == 4 && head.length == n && head[0] in "我你他她您" &&
            word[0] == head[0] && head[1] in "想要能会" && word[1] in "向对" &&
            word.regionMatches(2, head, 2, 2) &&
            org.fcitx.fcitx5.android.data.ranking.JiebaPos.current.posOf(word.substring(2)) == "v")
            return true
        if (initials) {
            // Quantities like 四万亿 and 上万元 are valid even without an individual entry.
            if (n > head.length || word.last() !in "与及把被既虽却而但或不没一也将有") return false
            return !known(word.takeLast(2)) && !word.endsWith("之一") && !word.endsWith("唯一")
        }
        if (head in verified && word[0] in "我你他她它您" && word[1] in "既及虽若把被与却而但" &&
            n > head.length && !known(word.substring(1, 3))) return true
        // Competing subject + noun from a different split. Preserve familiar verb phrases.
        if (head in verified && head.length == 3 && n == 3 && word[0] in "我你他她它您" &&
            word[1] !in "想要会能在是有到去来不没很真也就再和给对把被" &&
            head.first() != word.first() && !known(word.take(2))) {
            val tail = word.substring(1)
            // A frequent noun on the right says nothing about the pronoun boundary.
            // Keep productive predicates and attested subject/predicate transitions.
            return !known("要$tail") && !known("能$tail") &&
                !subjectPair(word.take(1), tail)
        }
        if (head.length < 4 || n > head.length) return false
        val changed = word.indices.firstOrNull { word[it] != head[it] } ?: return false
        // A near-copy cut one syllable short, with a substituted last character.
        if (n == head.length - 1 && changed == n - 1 && n >= 4)
            return !known(word.takeLast(2)) && !known(word.takeLast(3))
        // Short nominal homophones (颜色反应 / 焰色反应) can be separate technical
        // terms even when only one is in the compact keyboard dictionary.
        if (n == 4 && word.last() != '的') return false
        if (changed == n - 1 && n >= 5 && (3..4).any { known(word.substring(changed - it, changed)) })
            return false
        if (n != head.length || (head !in verified && n < 5) ||
            !word.regionMatches(changed + 1, head, changed + 1, n - changed - 1)) return false
        // Require evidence at the substitution itself. Unchanged words elsewhere in a
        // sentence cannot validate it. A new compound or a different name still survives.
        if (covered(word, changed)) return false
        return covered(head, changed) || (head in verified && changed == 0 && word.last() == '的')
    }

    private fun subjectPair(subject: String, tail: String): Boolean {
        val model = org.fcitx.fcitx5.android.data.lm.WordBigramProvider.get()
            ?.takeIf { it.isLoaded } ?: return false
        return model.bigram(subject, tail) < 0f
    }

    private fun covered(text: String, position: Int): Boolean {
        for (width in 2..minOf(4, text.length)) {
            for (start in maxOf(0, position - width + 1)..minOf(position, text.length - width)) {
                if (known(text.substring(start, start + width))) return true
            }
        }
        return false
    }

    // Only move an existing native selection. A synthesized substring would consume
    // the whole preedit and lose the remaining syllables.
    fun prefixSlot(words: List<String>, slot: Int = 1, native: (Int) -> Boolean): Int? {
        val shortModal = head.length == 4 && head[0] in "我你他她您" && head[1] in "想要能会"
        if (initials || (head.length < 5 && !shortModal) || slot !in 1..2 || words.size <= slot + 1 ||
            !native(slot) || words[slot].length >= head.length || head.startsWith(words[slot])) return null
        if (slot == 2 && (!head.startsWith(words[1]) || words[slot].length != 2 ||
                words[slot][0] != head[0] || head[0] !in "我你他她您")) return null
        val rest = slot + 1 until minOf(32, words.size)
        return rest.firstOrNull { i ->
            words[i].length in 2 until head.length && head.startsWith(words[i]) &&
                words[i] != words[1] && native(i) && !defer(words[i])
        } ?: if (slot == 2) rest.firstOrNull { i ->
            words[i].length == 1 && head.startsWith(words[i]) && native(i)
        } else null
    }

    fun indices(words: List<String>, eligible: (Int) -> Boolean): IntArray? {
        var kept: IntArray? = null
        var count = 0
        for (i in words.indices) {
            if (i > 0 && reject(words[i]) && eligible(i)) {
                if (kept == null) kept = IntArray(words.size) { it }
            } else {
                kept?.set(count, i)
                count++
            }
        }
        return kept?.copyOf(count)
    }
}

internal fun startsWithClassifier(text: String) = text.length >= 4 &&
    text[0] in "一两二三四五六七八九十几每这那" && text[1] in "个本家件张条辆只份杯"

internal fun incompleteInitial(word: String) =
    word.length == 3 && word.last() == '一' && word[1] in "谁在网是有"
