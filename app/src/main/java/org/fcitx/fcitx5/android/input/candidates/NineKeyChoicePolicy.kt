// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Only reorder words already licensed by the current spelling. */
internal object NineKeyChoicePolicy {
    /** A matching full spelling keeps first place. Reserve one slot for the other split. */
    fun reserveLongPairs(words: List<String>, pairs: List<String>, protectLeader: Boolean): List<String> {
        if (pairs.isEmpty()) return words
        val keep = if (protectLeader && words.isNotEmpty()) 1 else 0
        val head = words.take(keep)
        val remaining = pairs.filterNot { it in head }
        if (remaining.isEmpty()) return words
        val others = words.drop(keep).filterNot { it in remaining }
        val slots = if (protectLeader) 1 else 3
        return head + remaining.take(slots) + others.take(2) + remaining.drop(slots) + others.drop(2)
    }

    /** Unfiltered runs only. Retain the native leaders, then recover words
     * crowded out by prefix scans. Never add an item the user has hidden. */
    fun reservePriorityGrid(words: List<String>, verified: List<String>, blocked: Set<String>): List<String> {
        if (verified.isEmpty()) return words
        // Keep the two strongest choices. If a bucket has just one or two
        // verified spellings, surface those immediately after the leaders.
        val front = words.take(if (verified.size <= 2) 2 else 3)
        val inserts = verified.filterNot { it in blocked || it in front }.distinct()
        if (inserts.isEmpty()) return words
        val remaining = words.drop(front.size).filterNot { it in inserts }
        if (verified.size <= 2) return front + inserts + remaining
        // Keep spare places for single characters and native alternatives.
        return front + inserts.take(1) + remaining.take(2) + inserts.drop(1) + remaining.drop(2)
    }

    // The most recent choice may change, but the grid should retain other
    // learned homophones. Leave the front row and all commit indices there alone.
    fun reserveLearned(words: List<String>, familiar: List<String>, limit: Int = 6): List<String> {
        val front = words.take(8)
        val extra = familiar.filterNot(front::contains).distinct().take(limit)
        if (extra.isEmpty()) return words
        return front + extra + words.drop(8).filterNot(extra::contains)
    }

    // Full-buffer mixed readings must survive asynchronous prefix results.
    // Retain a stable winner and keep other valid homophones inside the grid.
    fun retainMixed(words: List<String>, matches: CommonReadings.Matches, length: Int,
                    previous: String?, isFullReading: (String) -> Boolean = { false }): List<String> {
        if (length < 6 || matches.exact.isNotEmpty()) return words
        // At six digits only rescue an unambiguous sentence from a one-character prefix.
        if (length == 6 && (words.firstOrNull()?.length != 1 ||
                matches.abbreviated.singleOrNull()?.length != 5)) return words
        val mixed = matches.abbreviated.filter { it.length in 4 until length }.take(4)
        if (mixed.isEmpty()) return words
        // A sentence splice can be just as long as the matching phrase. Check
        // spelling coverage before using character count to judge the leader.
        val head = words.firstOrNull()
        if (matches.priorityInitials.isNotEmpty() ||
            (head != null && head !in mixed && (head in matches.abbreviated || isFullReading(head)))) {
            return reserveLearned(words, mixed)
        }
        // Once an exact mixed candidate wins, its peers must stay above short prefixes too.
        val leader = head?.takeIf { it in mixed } ?: previous?.takeIf { it in mixed } ?: mixed.first()
        val front = listOf(leader) + mixed.filterNot { it == leader }
        return front + words.filterNot { it in front }
    }

    // Full spelling only. Two digits such as 97 are too ambiguous.
    fun semanticEmoji(code: String): String? = when (code) {
        "942674" -> "🤣" // xiao si
        "942658" -> "😂" // xiao ku
        "4242" -> "😁" // ha ha
        "74526" -> "🤔" // si kao
        "524946" -> "😊" // kai xin
        else -> null
    }

    private val collocations = mapOf(
        "小红书" to listOf("打开", "刷一刷", "发到", "看看", "种草"),
        "西红柿" to listOf("切个", "买点", "鸡蛋炒", "凉拌"),
        "小米" to listOf("买了台", "买了一部", "红米", "手机品牌"),
        "计算机" to listOf("学习", "电子", "一台", "量子"),
        "洛杉矶" to listOf("飞往", "美国的", "加州的"),
        "大疆" to listOf("无人机", "航拍", "云台", "买了台", "买了一台"),
        "大量" to listOf("需要", "投入", "处理", "消耗", "积累", "收集"),
        "早上" to listOf("明天", "每天", "清晨"),
        "晚上" to listOf("今天", "昨天"),
        "杭州" to listOf("西湖", "浙江省会"),
        "苏轼" to listOf("北宋", "东坡"),
        "李白" to listOf("诗仙", "唐代诗人")
    )

    fun contextWord(previous: String?, words: List<String>, pair: (String, String) -> Double): String? {
        if (previous.isNullOrBlank() || words.size < 2) return null
        val contextual = ReadingContext.preferred(words, previous)
        // A single accidental pair must not change a later first choice.
        var best = 0.06
        var winner: String? = null
        for (word in words) {
            val score = pair(previous, word) +
                if (word == contextual || collocations[word]?.any(previous::endsWith) == true) 0.12 else 0.0
            if (score > best) {
                best = score
                winner = word
            }
        }
        return winner
    }

    /** Evaluate the clock only for an actual collision. Explicit choices still win. */
    fun greeting(words: List<String>, hour: () -> Int): String? {
        if ("早上好" !in words || "晚上好" !in words) return null
        return when (hour()) {
            in 5..10 -> "早上好"
            in 18..23 -> "晚上好"
            else -> null
        }
    }

    fun choose(
        digits: String, native: String?, matches: CommonReadings.Matches,
        contextual: String?, learned: String?, completeSyllable: Boolean
    ): String? {
        if (matches.exact.isNotEmpty()) return contextual?.takeIf { it in matches.exact }
        if (completeSyllable || native == null) return null
        if (digits.length >= 5 && learned == null && contextual == null && native !in matches.abbreviated) {
            matches.abbreviated.singleOrNull()?.takeIf { it.length == digits.length }?.let { return it }
            // An unverified chain of one character per digit can be a synthetic
            // concatenation. Prefer a licensed mixed spelling with a full syllable.
            if (native.length >= digits.length && matches.priorityInitials.isEmpty()) {
                matches.abbreviated.firstOrNull { it.length in 2 until digits.length }?.let { return it }
            }
        }
        if (native.length < digits.length) {
            // Protect actual mixed spellings and single characters from initialisms.
            if (native.length < 2 || native in matches.abbreviated || digits.length < 3) return null
            return contextual?.takeIf { it in matches.abbreviated }
                ?: learned?.takeIf { it in matches.abbreviated }
                ?: matches.priorityInitials.firstOrNull { it.length == digits.length }
        }
        return contextual?.takeIf { it in matches.abbreviated }
            ?: learned?.takeIf { it in matches.abbreviated }
            ?: matches.priorityInitials.firstOrNull()
            // A character per key is often a rare dictionary tail or a decoder splice.
            // Require support from the compact readings index on ambiguous runs. Never
            // override a verified native reading just because the index ordered it later.
            ?: if (digits.length in 3..4 && native !in matches.abbreviated)
                matches.abbreviated.firstOrNull { it.length == digits.length } else null
    }
}
